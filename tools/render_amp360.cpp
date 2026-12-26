// Offline render through the SAME AMP360 renderer the app uses, so it can be compared with a reference renderer's export.
// build: g++ -std=c++17 -O2 -I app/src/main/cpp/aura tools/render_amp360.cpp -o render_amp360
// usage: ./render_amp360 input.wav output.wav [file.sofa]     input: 2, 6, 8 or 12 (7.1.4) channel PCM16/24/32 or float32 WAV
#include "aura_amp360.h"
#include "aura_sofa.h"
#include <cstdio>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <vector>
using namespace aura::a360;

static uint32_t le(const unsigned char* p, int n) { uint32_t v = 0; for (int i = 0; i < n; i++) v |= (uint32_t)p[i] << (8 * i); return v; }
static void die(const char* m) { fprintf(stderr, "%s\n", m); exit(1); }

int main(int argc, char** argv) {
    if (argc < 3) die("usage: render_amp360 input.wav output.wav [file.sofa]");
    FILE* f = fopen(argv[1], "rb"); if (!f) die("cannot open input");
    unsigned char h[12]; if (fread(h, 1, 12, f) != 12 || memcmp(h, "RIFF", 4) || memcmp(h + 8, "WAVE", 4)) die("not a RIFF/WAVE file (RF64 is not read)");
    int fmt = 0, ch = 0, rate = 0, bits = 0; uint32_t mask = 0; std::vector<unsigned char> data;
    for (;;) {
        unsigned char c[8]; if (fread(c, 1, 8, f) != 8) break;
        uint32_t n = le(c + 4, 4);
        if (!memcmp(c, "fmt ", 4) || !memcmp(c, "data", 4)) {
            std::vector<unsigned char> b(n); b.resize(fread(b.data(), 1, n, f));
            if (c[0] == 'f') {
                if (b.size() < 16) die("bad fmt chunk");
                fmt = (int)le(&b[0], 2); ch = (int)le(&b[2], 2); rate = (int)le(&b[4], 4); bits = (int)le(&b[14], 2);
                if (fmt == 0xFFFE && b.size() >= 40) { mask = le(&b[20], 4); fmt = (int)le(&b[24], 2); }
            } else data.swap(b);
        } else fseek(f, (long)n, SEEK_CUR);
        if (n & 1) fseek(f, 1, SEEK_CUR);
    }
    fclose(f);
    if (data.empty() || !(ch == 2 || ch == 6 || ch == 8 || ch == 12)) die("need 2, 6, 8 or 12 channels");
    if (!((fmt == 1 && (bits == 16 || bits == 24 || bits == 32)) || (fmt == 3 && bits == 32))) die("unsupported sample format");
    if (!mask) mask = ch == 2 ? 0x3 : ch == 6 ? 0x60F : ch == 8 ? 0x63F : 0x2D63F;
    int bps = bits / 8; size_t frames = data.size() / ((size_t)bps * ch), tail = (size_t)rate / 2;
    std::vector<float> in((frames + tail) * ch, 0.0f), out((frames + tail) * 2, 0.0f);
    for (size_t i = 0; i < frames * ch; i++) {
        const unsigned char* p = &data[i * bps];
        if (fmt == 3) memcpy(&in[i], p, 4);
        else { int32_t v = (int32_t)(le(p, bps) << (32 - bits)); in[i] = (float)(v / 2147483648.0); }
    }
    Renderer r; r.init(rate, ch, mask); if (ch == 2) r.setUpmix(true);
    if (argc > 3) {
        if (!loadSofa(r, argv[3], rate)) die("SOFA file could not be loaded");
    }
    for (size_t at = 0; at < frames + tail; at += 1024) {
        int k = (int)std::min<size_t>(1024, frames + tail - at);
        r.process(&in[at * ch], &out[at * 2], k);
    }
    FILE* o = fopen(argv[2], "wb"); if (!o) die("cannot write output");
    auto put = [&](uint32_t v, int n) { for (int i = 0; i < n; i++) fputc((v >> (8 * i)) & 255, o); };
    uint32_t bytes = (uint32_t)(out.size() * 4);
    fputs("RIFF", o); put(36 + bytes, 4); fputs("WAVEfmt ", o); put(16, 4); put(3, 2); put(2, 2); put(rate, 4); put(rate * 8, 4); put(8, 2); put(32, 2);
    fputs("data", o); put(bytes, 4); fwrite(out.data(), 4, out.size(), o); fclose(o);
    printf("rendered %zu frames, %d channels, %d Hz -> %s\n", frames, ch, rate, argv[2]);
    return 0;
}
