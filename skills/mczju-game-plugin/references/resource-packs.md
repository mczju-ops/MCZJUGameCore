# MCZJU 资源包发布与 HTTPS 直链

## 从文件路径得到下载地址

在 `server.mczju.com` 上，Nginx 将宿主机的 `/home/mczju2026/container/nginx/nginx/download/` 映射到容器的 `/usr/share/nginx/download/`，对应下载站的 URL 根目录。保留从 `resourcepack/` 开始的相对路径和文件名大小写。新游戏使用独立目录和版本化文件名，例如下表中的 `<game-id>/<file>.zip`。

| 用途 | 路径或直链 |
| --- | --- |
| 宿主机上传目标 | `/home/mczju2026/container/nginx/nginx/download/resourcepack/<game-id>/<file>.zip` |
| 校内 HTTPS | `https://download.mczju.com/resourcepack/<game-id>/<file>.zip` |
| 校外 HTTPS | `https://downloadp.mczju.com/resourcepack/<game-id>/<file>.zip` |
| 音乐插件现用校外 HTTP 代理 | `http://proxy.mczju.com:21004/resourcepack/<game-id>/<file>.zip` |

需要 HTTPS 时使用前两条下载线路。校外域名是 `downloadp`，保留末尾的 p。不要直接把 HTTP 代理改成 HTTPS。给客户端发送所选线路的完整 ZIP 直链和对应 SHA-1。若插件只支持一个地址且需要兼顾校外玩家，先验证校外 HTTPS 在目标网络可用。

## MCZJUMusicpack 的实际引用方式

2026-12-16 核对了小游戏服 `plugins/MCZJUMusicpack/config.yml` 和下载站的 [release.json](https://download.mczju.com/resourcepack/musicpack/release.json)。

- 音乐包发布在上述目录的 `musicpack/` 下。插件的 `pack/` 存放源文件，`output/` 存放本地构建结果，同名 ZIP 的哈希可能与发布版不同。
- `resource-pack.split.campus-base` 和 `external-base` 分别使用校内 HTTPS 和校外 HTTP 代理，目录均以 `/resourcepack/musicpack/` 结尾。生成清单时拼接文件名。
- `resource-pack.auto-update.manifest-url` 指向上面的校内清单。插件读取 `packs[]` 中每个包的 `file`、`campus-url`、`external-url`、`sha1` 和 `size_bytes`。清单供插件读取，客户端下载其中的 ZIP。其他插件按自身配置或 API 引用，无需照搬音乐包的自动更新机制。

## 发布和校验

1. 仅生成地址时无需写服务器。获准发布时，先核实 Nginx 挂载和站点根目录。用 SCP/SFTP 暂存 ZIP，核对文件后移入游戏自己的公开目录，确保 Nginx 可读。保留旧版本，不覆盖音乐包。使用清单时先发布所有 ZIP，验证通过后再更新清单。
2. 用下列示例检查两条 HTTPS 线路。发布新包时替换相对路径，将两次结果与待发布 ZIP 的 `sha1sum` 和字节数比较。校内地址需从校园网或校内服务器检查。

```bash
set -eu
path=resourcepack/musicpack/MCZJUMusicpack-zju.zip
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
for host in download.mczju.com downloadp.mczju.com; do
  url="https://$host/$path"
  echo "$url"
  status=$(curl -fsS -o "$tmp" -w '%{http_code}' "$url")
  test "$status" = 200
  unzip -tq "$tmp"
  wc -c < "$tmp"
  sha1sum "$tmp"
done
```

3. 确认两条直链均返回完整 ZIP 且哈希一致，再配置插件。报告上传路径、直链、40 位小写 SHA-1 和实际验证过的线路。未能访问的线路标明待验证。
