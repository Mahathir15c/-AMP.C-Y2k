# 16.1 (OG68)
- STEM Lab: rewritten model graph (FFT STFT outside the model, block-wise attention, dynamic length, fp16 weights).
- Reused direct tensor buffers and pinned outputs; denormals flushed to zero; table-driven resampler.
- Low memory mode: 3.9 s window. See AMPC_16.1_OG68_REPORT.md for measurements and limits.
- Convolver impulse loading: NaN / infinity samples become zero; long files are cut before resampling (less memory).
- Convolver: stores and multiplies only the non-mirrored half of the spectrum (less CPU and memory with long impulse responses).
- aura_uac.h: packet timing and feedback arithmetic for a future USB driver. Not connected to playback.
- Experimental USB driver test tone (DAC Control Center): UAC1/UAC2, 48 kHz, isochronous. Not used by playback. Untested on hardware.
