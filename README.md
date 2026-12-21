# VoxNexus TV Translator (ARM32 test build)

为 CM311-1SA / S905L3A / Android 9 / armeabi-v7a 制作的独立离线文字翻译测试程序。

## 目前版本做什么
- 本地加载 VoxNexus-MT-0.6B Q4_0 GGUF 模型。
- 英文（en）翻译为简体中文（zh-Hans）。
- 模型只需导入一次；之后离线使用。
- 显示引擎耗时、token数量，便于评估盒子性能。
- 不申请网络、麦克风等权限。

## 模型
从 Hugging Face 的 `voxnexusai/VoxNexus-MT-0.6B-GGUF` 下载 `VoxNexus-MT-0.6B-Q4_0.gguf`（约346MiB）。需要免费账号登录并在模型页面接受模型许可。将文件放入U盘，在盒子里通过“导入翻译模型”选择它。

## 自动构建
GitHub Actions 会在 push 或手动运行时构建 ARM32 APK。构建成功后，在 Actions 对应运行记录底部的 Artifacts 下载 APK。

## 注意
这是独立引擎验证版，不是字幕叠加版；先验证 S905L3A 上的速度、译文和内存稳定性，再决定如何接入播放器。模型推理内存约数百MB，2GB盒子仍需实机测试。

Engine: https://github.com/VoxNexusAI/voxnexus-mt.cpp (MIT code). Model license: VoxNexus MT Community License 1.0 plus Gemma Terms of Use; follow the model repository's terms and retain notices when redistributing the model.
