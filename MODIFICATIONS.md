# 修改说明（MODIFICATIONS）

本仓库是 **MyDouyin** 的修改版，不是上游官方发布。

- 上游项目：[margbug01/MyDouyin](https://github.com/margbug01/MyDouyin)
- 上游版权：Copyright 2026 margbug01
- 许可证：**Apache License 2.0**（见 [LICENSE](LICENSE)），第三方组件声明见 [NOTICE](NOTICE)
- 本仓库与上游作者无隶属、合作或背书关系

## 1. 本仓库的修改

相对上游 `main` 分支（基线 `v0.3.12`，commit `1beb0ff`）的改动：

| 修改 | 位置 | 说明 |
| --- | --- | --- |
| 1080P / 720P 档位允许 H.265 | `internal/dy/client.go`（`qualityClasses`） | 上游只有 4K/2K 允许 HEVC，1080P 的 H.265 档位会被直接丢弃 |
| 选流优先 H.265 | `internal/dy/client.go`（`playURL`） | 新增 `bestH265`，默认流与画质列表都改成“先 HEVC，缺失再回退 H.264” |
| 更新检查指向本仓库 | `internal/core/update.go`（`releaseBase` / `releaseGet`） | 更新检测走上游直连镜像 `dl.imclawd.tech`（版本号与上游一致，20 分钟左右同步）；APK 下载和 SHA-256 清单走本仓库 Release 的 `gh-proxy.com` 镜像（版本化清单 `SHA256SUMS-<version>` 避开镜像缓存滞后） |
| 自建构建流程 | `.github/workflows/selfbuild.yml` | 用 `git ls-remote` 检测上游提交、合并、重放补丁、`go test`、构建 APK 并发 Release |
| 补丁化维护 | `tools/*.patch`、`tools/apply-hevc-patch.sh` | 上游更新后自动重放补丁；冲突时脚本明确报错 |

以上改动对应本仓库的提交历史，可按 commit 逐条审阅。**未**修改：播放器、UI、接口签名、加密与下载逻辑。

## 2. 许可证合规

按 Apache License 2.0 第 4 条：

- 保留了上游的 [LICENSE](LICENSE) 与 [NOTICE](NOTICE)（含上游版权与第三方组件声明）；
- 修改过的文件与修改内容在本文件第 1 节逐条列明；
- 本仓库整体仍以 Apache License 2.0 分发（见 `LICENSE`）；
- 上游商标、项目名与 Logo 不随许可证授权，本仓库仅作事实性引用并明确标注“非官方”。

## 3. 已知的其他二改 / 衍生项目

以下项目同样基于 MyDouyin 或与其同名，**与本仓库及上游作者均无隶属关系**，仅作事实记录（截至 2026-12-13）：

- [catmint163/MyDouyin-Android-Tablet](https://github.com/catmint163/MyDouyin-Android-Tablet) —— MyDouyin 的安卓平板版，七源播放与搜索
- [065021/MyDouyin-Android](https://github.com/065021/MyDouyin-Android) —— 原生 Android 版，Kotlin + Compose + Media3 + 内嵌 Go 核心
- GitHub 上另有 **417 个 fork**（见上游 Forks 页面），绝大多数是原样镜像，不含实质修改

更早的 2018–2023 年同名仓库（如 `MyDouYin`、`myDouyinProject` 等）与上游项目无关，是各自独立的仿抖音练习项目。

## 4. 自行构建

```bash
go test -short . ./internal/...
./scripts/build-android-tv-core.sh
./scripts/build-android-tv.sh --test release
```

自构建的 APK 使用你自己的签名，与上游官方包不通用，安装前需先卸载官方版本。
