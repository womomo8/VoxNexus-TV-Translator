VoxNexus TV Translator

ARM32 Android Offline Translation App

VoxNexus TV Translator is a standalone offline text translation application for Android devices. It uses a local GGUF translation model to translate text without requiring an online translation API.

本项目是一个面向 Android 设备的独立离线文字翻译应用，使用本地 GGUF 模型进行翻译，无需依赖在线翻译 API。

Features | 主要功能

- Local AI translation using a GGUF model.

- Offline translation after the model is downloaded.

- Model download and local model import.

- Designed for ARM32 Android devices.

- Supports Android 9 and later.

- 使用 GGUF 模型进行本地 AI 翻译。

- 模型下载后可离线使用。

- 支持模型下载和本地导入。

- 面向 ARM32 Android 设备。

- 支持 Android 9 及以上版本。

Model | 翻译模型

Model: "VoxNexus-MT-0.6B-Q4_0.gguf"

Version: "1.0"

Size: approximately 362.85 MB

Official download:

"Download VoxNexus MT Model v1.0" (https://github.com/womomo8/VoxNexus-TV-Translator/releases/tag/model-v1.0)

Direct download:

"Download GGUF Model" (https://github.com/womomo8/VoxNexus-TV-Translator/releases/download/model-v1.0/VoxNexus-MT-0.6B-Q4_0.gguf)

SHA-256:

"8e5bb02399d158d5d4ddf0f9a705115b60d8c2af4f301de43d2bcea7e2b9cd97"

The model is distributed separately from the APK. Downloading a new APK does not require downloading the model again if the existing model file is retained.

模型与 APK 分开发布。更新应用时，如果已有模型文件仍然可用，无需重新下载模型。

Build | 构建

This repository uses GitHub Actions to build the Android application.

To build:

1. Open the Actions tab.
2. Select the Android ARM32 build workflow.
3. Run the workflow using Run workflow.
4. Download the generated APK from the workflow artifacts.

本项目使用 GitHub Actions 构建 Android 应用：

1. 打开仓库的 Actions 页面。
2. 选择 Android ARM32 构建工作流。
3. 点击 Run workflow。
4. 从构建产物中下载 APK。

The generated APK is currently provided as a GitHub Actions artifact.

当前 APK 通过 GitHub Actions 构建产物提供，尚未配置为 GitHub Releases 正式发布。

Target Platform | 目标平台

- Android 9 / API 28 and later
- ARM32 / "armeabi-v7a"
- Initial target device: CM311-1SA / S905L3A-B
- Limited-memory Android TV boxes

Project Scope | 项目定位

VoxNexus TV Translator is an independent offline text translation application.

It is separate from the LiveSub AI real-time subtitle system. Its translation engine may be reused by other applications through a suitable integration interface.

本项目专注于独立离线文字翻译。它与 LiveSub AI 实时字幕系统分开维护，未来可以通过合适的接口为其他应用提供翻译能力。

License and Model Terms | 许可与模型条款

Please refer to the license and model terms included with the official model release before using or redistributing the model.

使用或再分发模型前，请阅读官方模型 Release 中附带的许可和模型使用条款。
