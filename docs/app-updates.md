# 应用更新

应用进入前台时静默检查，发现新版后显示更新弹窗。设置页提供“检查更新”；手动检查显示“正在检查更新”，无新版时显示“暂时没有更新”。

更新信息来自本仓库最新正式 Release 的 `update.json`：

`https://github.com/earthpanda/ACGTV/releases/latest/download/update.json`

APK 使用同一仓库的 GitHub Release 下载地址，通过 OkDownload 下载。取消、失败后重新下载，不续传；安装前核验大小、SHA-256、包名、版本和签名，由系统确认安装。安装成功后，下次启动清理下载文件。

## 发布准备

首次安装包含更新功能的版本后，后续正式 Release 才能通过更新清单升级。发布前递增 `versionCode` 和 `versionName`，保留原签名；Release 标题、标签、APK 版本和清单版本应一致。保留更低版本且同包名、同签名的基线 APK，供真实升级验收。

签名配置保存在仓库外，通过 Gradle 属性 `acgtvSigningProperties` 或环境变量 `ACGTV_SIGNING_PROPERTIES` 指向 properties 文件。该文件的 `storeFile` 指定签名文件，还可配置 `keyAlias`、`storePassword` 和 `keyPassword`。配置存在时 Debug 与 Release 共用该签名；缺少配置时禁止生成 Release。不要将签名文件或凭据提交到仓库。

使用已经签名的 APK 生成清单：

```powershell
python tools/create_update_manifest.py --repository earthpanda/ACGTV --tag v0.1.1 --apk path/to/ACGTV-0.1.1.apk --aapt path/to/aapt.exe --output path/to/update.json
```

示例版本仅演示命令；以实际 APK 和正式发布版本为准。将 APK 和清单上传至同一正式 Release。普通代码推送不会创建 Release 或更新清单。

## 验证范围

`ReleaseSourceTest` 检查版本比较、下载来源和校验字段；`UpdateDialogTest` 使用明确的模拟更新信息验证遥控器焦点与返回取消，不发起下载。真实检查、下载和安装升级需使用正式 Release 验收，不能用模拟弹窗代替。
