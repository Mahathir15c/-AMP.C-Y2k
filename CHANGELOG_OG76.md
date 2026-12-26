# OG76 — AMP.C 18.7
- AMP360 decodes Atmos objects (E-AC-3 JOC, TrueHD) with oadec, rendered to 7.1.4 then binaural.
- Load a custom SOFA HRTF; 7.1.4 speaker meters and decoder messages on the AMP360 card.
- New tool: tools/compare_renders.py.
- Build needs Rust (the notebook installs it). Libraries are now extracted on install (useLegacyPackaging).
- Not verified on Android: see AMP360.md for the capability matrix.
