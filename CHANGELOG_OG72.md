# AMP.C 18.0 (OG72): AI Audio Architect

Open it from the button above STEM Lab.

- Google sign-in happens in Chrome on AI Studio; the API key is pasted once and stored encrypted (Android Keystore).
- Model picker (Flash models) with free-limit text and today's request count. Published limits are estimates; a limit returned by Google replaces them.
- Can change: 16-band PEQ (automatic preamp), crossfeed, limiter, compressor, saturation, bit-perfect. Cannot change volume or USB settings.
- Preview / Apply / Discard, 10-step undo, editable remembered setup. Music and app topics only.
- No Gemini Pro badge: third-party apps cannot read or use that subscription.

Status: proposal clamping tested on host (tools/desktop-tests/AiPlanTest.java); Java compile-checked. No live Gemini request, APK build or phone test done here.
