# Third-party components (STEM Lab, OG68)

- HTDemucs weights (Demucs, Meta Platforms): MIT License. https://github.com/facebookresearch/demucs
- ONNX export used as build input: hi-ogawa/demucs-onnx, release models-2026-07-11. https://github.com/hi-ogawa/demucs-onnx
  Check that repository's licence terms for the export before redistributing.
  htdemucs.onnx  sha256 3cd5e05e5a28096c946e762c3214981a0952fc9be6c16390b6938dbe128caeee
  dft.bin        sha256 80473321a5e43a947397e877d25bb4f0f5a0d5d55a577cfe731f3fd8b225bc38  (removed from the shipped graph)
- Shipped model assets/stem/htdemucs_og68.onnx (graph rewritten by tools/stem/build_model.py, weights stored as float16, not retrained)
  sha256 09fd77e632b624a539c209880d05330f70228fbab4ea3614c4dddc9983a6b371
- ONNX Runtime 1.23.2 (Microsoft): MIT License.

## librempeg (GPL-3.0-or-later)
AC-3 / E-AC-3 / TrueHD / AC-4 decoders and demuxers from the FFmpeg fork, commit 20caceee55e5eec77edcd7e710696479c76e8130, built by tools/ffmpeg/build_ffmpeg.sh. https://github.com/librempeg/librempeg

## MIT KEMAR HRTF measurements
Bill Gardner and Keith Martin, MIT Media Lab, 1994 (SOFA copy from the libmysofa project). Used, equalised, in aura_hrir.h.
https://sound.media.mit.edu/resources/KEMAR.html

## oadec (18.7)
GPL-3.0-only. https://github.com/blast1see/oadec, commit 2f6a592. Built as a separate executable by tools/oadec/build_oadec.sh.

## libmysofa (18.7)
BSD-3-Clause, Copyright Symonics GmbH and contributors; includes the Speex resampler (BSD). See app/src/main/cpp/mysofa/LICENSE.
