# libhexhandwriting

JNI bridge for the offline simplified-Chinese handwriting model used by
Labs › Keyboard › Handwriting input. Built by the app's CMake as a shared
library (`libhexhandwriting.so`, loaded only when the lab is on).

## Sources

- `preprocess.c` / `preprocess.h`: the shared 64x64 preprocessing from
  [Ismantic/Handwritten](https://github.com/Ismantic/Handwritten) at commit
  `0e83ffe972b71ddbc4a099d06ada2302245cee1d` (Apache-2.0; see
  `assets/licenses/handwritten-apache-2.0.txt`). Unmodified.
- `hexhandwriting.cpp`: adapted from the same project's
  `android/runtime/src/main/jni/hccr_jni.cc`, with a single `nativeRecognize`
  entry point (preprocess + NCNN inference + softmax top-k).
- Model assets in `assets/handwriting`: NCNN INT8 MobileNetV2 weights
  (`model.ncnn.param`, `model.ncnn.bin`) and `charset.json` for the 3755
  GB2312 level-1 characters, from the `Ismantic/Handwritten` model release on
  Hugging Face (Apache-2.0). SHA-256 pinned in `assets/handwriting/SHA256SUMS`
  and checked by Gradle's `verifyHandwriting`.
- NCNN 20261020 (BSD-3-Clause; see `assets/licenses/ncnn-bsd-3.txt`): the
  prebuilt `ncnn-20261020-android.zip` arm64-v8a static library, downloaded and
  unpacked by Gradle's `prepareNcnn` into `build/generated/ncnn` and passed to
  CMake as `HEX_NCNN_DIR`. The same `check-imports.cmake` post-build check as
  `hexspeech`/`hexenglish` runs on the library.
