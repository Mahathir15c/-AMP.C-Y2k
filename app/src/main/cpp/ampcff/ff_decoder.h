// Small pull decoder over FFmpeg for AC-3 / E-AC-3 / TrueHD (raw streams, MP4, MKV). Host-testable.
// FFmpeg decodes the channel bed of these formats; it does NOT decode Atmos objects (JOC / TrueHD object substream).
#pragma once
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
}

namespace ampcff {

class Decoder {
public:
    int rate = 0, channels = 0;
    uint32_t mask = 0;      // WAVE channel mask
    bool atmos = false;     // the stream says it carries Atmos (only the bed is decoded)
    int64_t durationMs = 0;
    std::string codec, error;

    ~Decoder() { close(); }

    // fd >= 0: read from that descriptor, otherwise from path
    bool open(const char* path, int fd) {
        close();
        AVDictionary* o = nullptr;
        if (fd >= 0) av_dict_set_int(&o, "fd", fd, 0);
        int r = avformat_open_input(&fmt_, fd >= 0 ? "fd:" : path, nullptr, &o);
        av_dict_free(&o);
        if (r < 0) return fail("cannot open", r);
        if ((r = avformat_find_stream_info(fmt_, nullptr)) < 0) return fail("no stream info", r);
        const AVCodec* c = nullptr;
        stream_ = av_find_best_stream(fmt_, AVMEDIA_TYPE_AUDIO, -1, -1, &c, 0);
        if (stream_ < 0 || !c) return fail("no AC-3 / E-AC-3 / TrueHD audio", stream_);
        AVStream* st = fmt_->streams[stream_];
        ctx_ = avcodec_alloc_context3(c);
        avcodec_parameters_to_context(ctx_, st->codecpar);
        ctx_->pkt_timebase = st->time_base;
        AVDictionary* co = nullptr;
        if (st->codecpar->codec_id == AV_CODEC_ID_AC3 || st->codecpar->codec_id == AV_CODEC_ID_EAC3)
            av_dict_set(&co, "drc_scale", "0", 0);   // full dynamic range
        r = avcodec_open2(ctx_, c, &co);
        av_dict_free(&co);
        if (r < 0) return fail("decoder", r);
        codec = c->name;
        durationMs = fmt_->duration > 0 ? fmt_->duration / (AV_TIME_BASE / 1000) : 0;
        pkt_ = av_packet_alloc();
        frm_ = av_frame_alloc();
        eof_ = false;
        if (!decodeFrame()) return fail("no audio frames", -1);   // learns rate / layout / profile
        return true;
    }

    // Compressed packets for an external object decoder (no decoding here). E-AC-3 and TrueHD only.
    bool openDemux(const char* path, int fd) {
        close();
        AVDictionary* o = nullptr;
        if (fd >= 0) av_dict_set_int(&o, "fd", fd, 0);
        int r = avformat_open_input(&fmt_, fd >= 0 ? "fd:" : path, nullptr, &o);
        av_dict_free(&o);
        if (r < 0) return fail("cannot open", r);
        if ((r = avformat_find_stream_info(fmt_, nullptr)) < 0) return fail("no stream info", r);
        stream_ = av_find_best_stream(fmt_, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
        if (stream_ < 0) return fail("no audio", stream_);
        const AVCodecID id = fmt_->streams[stream_]->codecpar->codec_id;
        if (id != AV_CODEC_ID_EAC3 && id != AV_CODEC_ID_TRUEHD) return fail("not E-AC-3 / TrueHD", -1);
        codec = id == AV_CODEC_ID_EAC3 ? "eac3" : "truehd";
        rate = fmt_->streams[stream_]->codecpar->sample_rate;
        durationMs = fmt_->duration > 0 ? fmt_->duration / (AV_TIME_BASE / 1000) : 0;
        pkt_ = av_packet_alloc();
        return true;
    }

    // Size of the next packet copied into dst, 0 at the end of the stream, -1 if it does not fit.
    int readPacket(uint8_t* dst, int cap) {
        while (av_read_frame(fmt_, pkt_) >= 0) {
            const bool mine = pkt_->stream_index == stream_;
            const int n = pkt_->size;
            if (mine && n > 0 && n <= cap) std::memcpy(dst, pkt_->data, n);
            av_packet_unref(pkt_);
            if (mine && n > 0) return n <= cap ? n : -1;
        }
        return 0;
    }

    bool seekDemux(int64_t ms) {
        AVStream* st = fmt_->streams[stream_];
        const int64_t start = st->start_time == AV_NOPTS_VALUE ? 0 : st->start_time;
        return av_seek_frame(fmt_, stream_, start + av_rescale_q(ms, AVRational{1, 1000}, st->time_base), AVSEEK_FLAG_BACKWARD) >= 0;
    }

    // interleaved float, up to maxFrames; 0 = end of stream
    int read(float* dst, int maxFrames) {
        int done = 0;
        while (done < maxFrames) {
            if (at_ >= buf_.size() && !decodeFrame()) break;
            const int have = (int)((buf_.size() - at_) / channels);
            const int n = have < maxFrames - done ? have : maxFrames - done;
            std::memcpy(dst + (size_t)done * channels, buf_.data() + at_, sizeof(float) * n * channels);
            at_ += (size_t)n * channels;
            done += n;
        }
        return done;
    }

    bool seek(int64_t ms) {
        AVStream* st = fmt_->streams[stream_];
        const int64_t start = st->start_time == AV_NOPTS_VALUE ? 0 : st->start_time;
        const int64_t ts = start + av_rescale_q(ms, AVRational{1, 1000}, st->time_base);
        if (av_seek_frame(fmt_, stream_, ts, AVSEEK_FLAG_BACKWARD) < 0) return false;
        avcodec_flush_buffers(ctx_);
        buf_.clear(); at_ = 0; eof_ = false;
        return true;
    }

    void close() {
        if (frm_) av_frame_free(&frm_);
        if (pkt_) av_packet_free(&pkt_);
        if (ctx_) avcodec_free_context(&ctx_);
        if (fmt_) avformat_close_input(&fmt_);
        buf_.clear(); at_ = 0; rate = channels = 0;
    }

private:
    bool fail(const char* what, int code) {
        char e[128] = {0};
        av_strerror(code, e, sizeof e);
        error = std::string(what) + " (" + e + ")";
        close();
        return false;
    }

    bool decodeFrame() {
        for (;;) {
            int r = avcodec_receive_frame(ctx_, frm_);
            if (r == 0) {
                if (take()) return true;
                continue;
            }
            if (r != AVERROR(EAGAIN) || eof_) return false;
            r = av_read_frame(fmt_, pkt_);
            if (r < 0) { eof_ = true; avcodec_send_packet(ctx_, nullptr); continue; }
            if (pkt_->stream_index == stream_) avcodec_send_packet(ctx_, pkt_);   // a damaged packet is skipped
            av_packet_unref(pkt_);
        }
    }

    bool take() {
        const int ch = frm_->ch_layout.nb_channels, n = frm_->nb_samples;
        if (ch < 1 || ch > 32 || n < 1) return false;
        if (channels && (ch != channels || frm_->sample_rate != rate)) return false;   // layout changes are not followed
        channels = ch;
        rate = frm_->sample_rate;
        mask = frm_->ch_layout.order == AV_CHANNEL_ORDER_NATIVE ? (uint32_t)frm_->ch_layout.u.mask : 0;
        atmos |= (ctx_->codec_id == AV_CODEC_ID_EAC3 && ctx_->profile == AV_PROFILE_EAC3_DDP_ATMOS)
                 || (ctx_->codec_id == AV_CODEC_ID_TRUEHD && ctx_->profile == AV_PROFILE_TRUEHD_ATMOS);
        buf_.resize((size_t)n * ch);
        at_ = 0;
        const AVSampleFormat f = (AVSampleFormat)frm_->format;
        const bool planar = av_sample_fmt_is_planar(f);
        for (int c = 0; c < ch; c++) {
            const uint8_t* p = frm_->extended_data[planar ? c : 0];
            const int step = planar ? 1 : ch, off = planar ? 0 : c;
            for (int i = 0; i < n; i++) {
                const size_t k = (size_t)i * step + off;
                float v = 0;
                switch (av_get_packed_sample_fmt(f)) {
                    case AV_SAMPLE_FMT_FLT: v = ((const float*)p)[k]; break;
                    case AV_SAMPLE_FMT_S16: v = ((const int16_t*)p)[k] / 32768.0f; break;
                    case AV_SAMPLE_FMT_S32: v = ((const int32_t*)p)[k] / 2147483648.0f; break;
                    default: break;
                }
                buf_[(size_t)i * ch + c] = v;
            }
        }
        return true;
    }

    AVFormatContext* fmt_ = nullptr;
    AVCodecContext* ctx_ = nullptr;
    AVPacket* pkt_ = nullptr;
    AVFrame* frm_ = nullptr;
    int stream_ = -1;
    bool eof_ = false;
    std::vector<float> buf_;
    size_t at_ = 0;
};

}  // namespace ampcff
