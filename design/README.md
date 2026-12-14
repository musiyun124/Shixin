# 拾信图标

`shixin-icon-source.png` 是用户绘制的原始线稿（1254×1254，白底）。

`MakeIcons.java` 从原图生成 `app/src/main/res` 下的桌面图标：

```bash
javac design/MakeIcons.java
java -cp design MakeIcons design/shixin-icon-source.png app/src/main/res
```

输出包括：

- `mipmap-*/ic_launcher.png` 与 `ic_launcher_round.png`：48～192 px 的方形圆角和圆形图标。
- `drawable-nodpi/ic_launcher_foreground.png`：自适应图标前景层。
- `drawable-nodpi/ic_launcher_monochrome.png`：Android 13 单色主题图标。
- `values/ic_launcher_background.xml` 与 `mipmap-anydpi-v26/*.xml` 由工程固定提供，不由脚本生成。

修改图标后重新运行脚本，再用 `./build.sh` 打包。桌面启动器可能缓存旧图标，覆盖安装后如未刷新，重启启动器或设备即可。
