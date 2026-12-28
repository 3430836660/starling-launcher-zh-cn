# 在 Windows 上构建 v29

本仓库只适配官方 Starling 0.9.3 的 ARM64 版本。脚本会校验 APK 和 Java 运行包的 SHA-256，并检查原生库布局。升级上游时，需要重新核对字体、语言资源和界面函数位置。

## 1. 工具

使用 Python 3.13、JDK 17、Android SDK Platform 35 与 Build Tools 35.0.0、Rust stable（Windows x86_64 MSVC）和 aarch64-linux-android 目标。将 java 和 javac 加入 PATH。

准备 [smali 和 baksmali 2.5.2](https://github.com/JesusFreke/smali/releases/tag/v2.5.2) 以及运行依赖。SMALI_HOME 指向装有这些 JAR 的目录。可以使用 Maven 的 dependency:copy-dependencies 获取 org.smali:smali:2.5.2 与 org.smali:baksmali:2.5.2 的传递依赖。

```powershell
py -3.13 -m pip install -r requirements.txt
rustup target add aarch64-linux-android
$env:STARLING_RUST = rustc --print sysroot
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:SMALI_HOME = "$PWD\inputs\smali"
```

## 2. 放入本地输入

创建 inputs 目录并放入以下文件。所有二进制输入均在 Git 忽略列表内。

| 本地文件名 | 来源 |
| --- | --- |
| starling-0.9.3-arm64-v8a.apk | [官方 v0.9.3](https://github.com/starling-client/starling/releases/tag/v0.9.3) |
| jre25-android-arm64.tar.xz | [AngelAuraMC OpenJDK 25](https://github.com/AngelAuraMC/angelauramc-openjdk-build/releases/tag/download_jre25) |
| NotoSansSC-source.ttf | [Noto Sans SC](https://github.com/google/fonts/tree/main/ofl/notosanssc) 的静态简体中文 TTF，重命名为左侧文件名 |

v29 测试所用字体 SHA-256 为 `af08db57389a5c07c664c731fbe204949f0abce3256f95fda378576160df25c5`。其他版本的字形和排版可能不同，构建时会检查启动器词表的字形覆盖。

## 3. 构建和测试

```powershell
py -3.13 scripts/build.py
py -3.13 -m unittest discover -s tests -v
```

默认结果为 dist/Starling-0.9.3-zh-v29-unsigned.apk。未签名的 APK 不能直接安装。构建前可将 STARLING_KEYSTORE 指向自己的密钥库，由 apksigner 在终端交互读取密码。请勿将密码写入脚本或提交密钥。已存在同名输出时，先备份该输出。

构建时只从官方原包读取 DEX 和资源，Java 组件来自 android 目录。Rust 模块在本地编译并与指定的官方原生库组合。构建不需要早期汉化 APK，也不需要旧版工作区。

## 4. 维护翻译

常见按钮和提示使用 i18n/launcher.json。添加完整的原文与译文，保留格式占位符。修改动态计数、进度和组合句时，同时检查 native/launcher_zh.rs。更新提示的版本号和服务地址在 android/UpdateChecker.java 中。自建发行渠道请配置自己的更新服务和下载地址。

tests/ProbeJava.java 是供 Android 环境独立验证的解压测试，不会打包进应用。它接收待测 APK 路径和一个尚不存在的临时目录，逐项检查运行包并清理本次测试目录。
