# Trama

原生 Android TV 红果短剧客户端（专为 32 位 `armeabi-v7a` / 192 MB Dalvik 堆电视优化，如小米电视 S Pro）。

协议内核提取自 [kuoluoss/zhenguojian](https://github.com/kuoluoss/zhenguojian) 的红果鉴（`hongguo`）模块，前端使用原生 **Kotlin + Jetpack Compose + Media3 ExoPlayer** 彻底重构，并采用 Apple 极简黑白图标与 tvOS Liquid Glass 客厅交互体系。

## 解耦架构设计

为避免后续更新某一功能引发连锁失效，工程按 6 个严格边界隔离：

1. **协议边界 (`core-go/` + `app/src/main/cpp/trama_jni.c` + `data/nativebridge/NativeGateway.kt`)**
   - 仅 `JniNativeGateway` 接触 JNI；上层全部依赖 `DramaRepository` 接口。
   - 上游红果签名或域名变更时，只需更新 `core-go/core/` 或 `config/upstream.json`，无需改动任何 UI 代码。
2. **领域与数据层 (`domain/` + `data/cache/DetailCache.kt` + `data/repository/HongguoDramaRepository.kt`)**
   - 内存/磁盘详情缓存独立为 `DetailCache`，与网络层解耦。
3. **本地持久化 (`data/local/SharedPrefsLibraryStore.kt`)**
   - 追剧、观看历史与设置独立实现 `LibraryStore`，不依赖 Go 核心。
4. **播放器引擎 (`player/`)**
   - `PlayerExoFactory`：12 MB 低内存 `LoadControl` + 动态请求头；
   - `PlaybackController`：线路自动轮换、下一集预加载、160 ms 防连按节流、进度落盘；
   - `PlayerKeyHandler`：独立的遥控器键位映射。
5. **轻量零反射容器 (`di/TramaContainer.kt`)**
   - 手动装配依赖，零反射开销。
6. **UI 与构建隔离 (`ui/` + `scripts/build_core_android.py`)**
   - Go NDK 交叉编译与 Gradle Android 打包分离，互不耦合。

## 遥控器操作

- **上 / 下键**：切换上一集 / 下一集
- **确认键（OK）**：暂停 / 继续（报错时一键重试）
- **左 / 右键**：快退 / 快进 10 秒
- **长按右键**：临时 3.0x 倍速快进，松手恢复
- **菜单键（Menu）**：呼出 50 集分组选集侧栏
- **返回键（Back）**：分层退出（先收浮层 -> 回详情 -> 首页二次确认退出）

## 构建方式

推送到 GitHub 后，`.github/workflows/build-tv.yml` 会自动交叉编译 `armeabi-v7a` 的 `libtrama_core.so` 并构建 `Trama-v1.0.0-armeabi-v7a.apk`。
