# Etcher

安卓版 balenaEtcher —— 把 `.img` / `.img.gz` 镜像写入 U 盘或 SD 卡，制作树莓派、香橙派、NanoPi R2S 等单板机的启动卡。

balenaEtcher 官方只有 Windows / macOS / Linux 桌面版，没有安卓版，所以用 Android 原生能力重写了一个。

## 功能

- **写入镜像**：`.img` 直接写；`.img.gz` 自动解压后写
- **目标设备识别**：自动列出接在手机上的 U 盘 / SD 卡（节点 + 容量 + 型号），排除内部存储
- **分块写入**：8 MB 一块 `dd` 写入，带实时进度与百分比
- **MD5 校验**：写完后可比对源镜像与卡上数据的 MD5
- **格式化 U 盘**：FAT32 / exFAT / ext4，重建分区表 + 建文件系统，卷标固定 `ETCHER`
- **深色模式**：跟随系统 / 浅色 / 深色 三态，说明页同步变色
- **中文使用说明**：内置说明页，含常见问题

## 系统要求

- Android 5.0+（minSdk 21，targetSdk 34）
- **必须 root**（Magisk / KernelSU / APatch）
- 手机支持 USB OTG 或 OTG 读卡器

> 本机不要在未授权 root 的机型上用：应用需要直接读写 `/dev/block/sdX` 块设备，普通应用权限做不到。

## 安装

下载 Release 里的 `EtcherCN-*.apk`，或用 ADB：

```bash
adb install -r EtcherCN-1.1.apk
```

APK 用 debug 证书签名，覆盖安装前请先卸载旧版本（签名不同不能共存）。

## root 授权

不同 root 方案授权方式不一样，**未授权时应用会探测失败**（多数方案会对未授权应用隐藏 `su`）：

| 方案 | 操作 |
|---|---|
| APatch | APatch → 超级用户 → 右上角 `+` → 勾选 Etcher → 保存 |
| KernelSU | KernelSU → 超级用户 → 选择 Etcher → 允许 |
| Magisk | Magisk → 超级用户 → 允许 Etcher |

授权按 UID 记录，**重装后 UID 可能变化，需要重新授权**。

应用启动时会依次尝试这些路径的 `su`：

```
su
/data/adb/ap/bin/su
/data/adb/ksu/bin/su
/data/adb/magisk/su
/system/xbin/su
/system/bin/su
```

## 使用

1. 点「选择镜像文件」，选 `.img` / `.img.gz`
2. 点「刷新并选择目标设备」，核对容量与型号后选目标
3. 点「开始写入」，二次确认后写入
4. 写完点「校验写入结果」做 MD5 比对
5. 系统里安全弹出卡，拔下装到设备上通电启动

格式化：点「格式化目标设备」→ 选文件系统 → 确认。会**重建分区表**，原分区结构一起消失。

## 构建

不需要 Android Studio / Gradle，只用 aapt2 + javac + d8 + apksigner：

```bash
# 依赖：Android SDK platforms/android-34 + build-tools（aapt2、d8、zipalign、apksigner）
# 路径通过 ANDROID_SDK / BUILD_TOOLS / ANDROID_JAR 覆盖，默认 /root/sdk
./build.sh
# 产物：out/EtcherCN.apk
```

`build.sh` 会依次做：aapt2 compile → aapt2 link（manifest+res+assets）→ javac → d8 → 打包 classes.dex → zipalign → apksigner 签名。

## 目录结构

```
AndroidManifest.xml
build.sh                      # 一键构建
assets/help.html              # 内置中文说明页
res/values/strings.xml        # 应用名
res/drawable/ic_launcher.xml  # 图标（vector）
src/com/dsh/etchercn/
  MainActivity.java           # 主界面：写入 / 校验 / 格式化 / 主题
  HelpActivity.java           # WebView 说明页
```

## 实现要点

- **写入**：`dd if=<img> of=/dev/block/<node> bs=1M skip=N seek=N count=M conv=notrunc` 分块执行，每块更新进度；全部写完 `sync` 刷盘
- **校验**：`md5sum <img>` 对比 `head -c <size> /dev/block/<node> | md5sum`
- **格式化**：先卸载已挂载分区 → `sgdisk --zap-all` → `sgdisk --new=1:0:0` → `newfs_msdos -F 32` / `mkfs.exfat` / `mkfs.ext4 -F`
- **主题**：`Theme_DeviceDefault` 与 `Theme_DeviceDefault_Light` 切换 + `recreate()`；说明页用 CSS 变量注入深色配色，并关闭 WebView 自动深色化避免覆盖

## 免责声明

写入与格式化都会销毁目标设备上的全部数据。选错设备造成的损失由使用者自行承担，操作前请核对容量与型号。

## License

MIT
