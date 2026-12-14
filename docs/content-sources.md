# 内容接入与验证

2026-12-14 在 Windows x64 用 HTTPS Range 请求文件开头 512 字节。下面三条均返回 206。随后使用应用同源 Retrofit/OkHttp 代码核对格式标记。毫秒数为单次获取及检查耗时，包含网络波动。

|测试媒体|标记|耗时|
|---|---|---|
|[Big Buck Bunny MP4](https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4)|ftyp|809 ms|
|[Angel One HLS](https://storage.googleapis.com/shaka-demo-assets/angel-one-hls/hls.m3u8)|#EXTM3U|301 ms|
|[Angel One DASH](https://storage.googleapis.com/shaka-demo-assets/angel-one/dash.mpd)|MPD|415 ms|

另一个 gtv-videos-bucket/sample/BigBuckBunny.mp4 地址返回 403，已排除。以上是测试素材。尚无真实短剧服务的接口文档、访问许可、账号授权流程或可交叉验证的剧目映射。

```powershell
. .\scripts\env.ps1
Invoke-TvGradle '-PcoreOnly' :core:configTool '-Poperation=probe'
```

## ContentProvider v1

getHome 获取目录，getCategories 以来源分类，getCategoryContents 按来源筛选，search 在已取得的标题中匹配。getDramaDetail、getEpisodes 使用稳定 ID。resolvePlayback 和 refreshPlayback 读取最新剧集记录。checkHealth 在样片上验证 MP4 文件头，在目录源上解析首部首集。

samples 为内置样片。catalog 为自有或获授权的 HTTPS JSON 目录，每条来源配置创建独立实例。sources.json 的 address 为无凭据、无查询串的完整 HTTPS URL。apiVersion 固定为 1。客户端 GET 追加 lang 与 limit，默认 zh-CN 和 50，上限 100。响应最多 1 MiB，使用 UTF-8。以下结构为契约示例，example.org 是占位域名。

```json
{
  "items": [{
    "id": "seriesA",
    "title": "授权测试作品",
    "episodes": [{
      "id": "ep1",
      "title": "第一集",
      "streams": [
        {"url": "https://example.org/media/1.m3u8", "format": "hls", "codec": "avc", "height": 720}
      ]
    }]
  }]
}
```

单轨可把流字段放在剧集对象上。format 可选 mp4、hls、dash。expiresAt 为可选 Unix 毫秒值，剩余不足 15 秒的地址触发重新获取。cover 为作品级 HTTPS 图片。resolver-profile.json 可替换 items、id、title、episodes、url 五个键名，使用固定层级。新增返回字段可以忽略。内容服务不能在公开配置里放登录信息或带签名的临时播放地址。

跨服务备用映射仅用于已核实的目录来源。在 sources.json 顶层添加 mirrors 数组，元素形如 `{"from":"a/seriesA/ep1","to":"b/showB/e01","authorized":true}`。启用前由签名者验证两边授权、正片版本、时长和内容一致性。两边 ID 均须唯一且稳定。暂缺真实映射，保持空数组。
