# 番阅 FanYue

参考 Wenku8 轻小说文库 2.x 的界面风格，功能侧对齐番茄小说下载器的「搜索 → 详情 → 缓存 → 阅读/导出」流程。

## 功能
- 书架 / 搜索 / 排行 / 我的 四栏
- 搜索（番茄网页搜索接口，失败可粘贴 `fanqienovel.com/page/<id>` 链接）
- 书籍详情 + 目录解析（/page/<id>）
- 单章 / 全书缓存到本机
- 阅读器：WebView 渲染，支持正文字体（番茄混淆字体随页面加载，显示正确）
- 网络自检：在「我的」一键检测书籍页 / 目录 / 正文 / 搜索四个环节

## 构建
GitHub Actions：`build-apk`（workflow_dispatch）→ Artifact / Release。

本地需 JDK 17 + Gradle 8.7 + Android SDK 34。
