# VoxNexus TV Translator — ARM32 text test

This is a standalone offline text-translation test app for Android 9+ / armeabi-v7a.
It is not yet the live-TV subtitle overlay integration.

## Build
Push this project to the repository root on GitHub. GitHub Actions downloads the
official VoxNexus engine v0.1.3, builds the Android app, and publishes a debug APK
as a workflow artifact.

## Model
On first launch, import `VoxNexus-MT-0.6B-Q4_0.gguf` from the official gated model
repository: https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B-GGUF
Sign in to Hugging Face and accept the model terms first. The model is not bundled
in this source archive or APK. The app runs translation locally after import.

## Target
armeabi-v7a, Android 9/API 28 minimum, suitable for initial testing on the
CM311-1SA / S905L3A box. Actual speed and memory use must be measured on the box.
