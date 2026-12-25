// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

import fi.iki.elonen.NanoHTTPD
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Read-only, scoped to a single visit to the diagnostics screen and one local IPv4 address.
class LinkProbe(private val ip: String) : NanoHTTPD(ip, 0) {
    private val path = "/" + UUID.randomUUID()
    val address get() = "http://$ip:$listeningPort$path"
    private val reached = MutableStateFlow(false)
    val reachable = reached.asStateFlow()

    override fun serve(session: IHTTPSession): Response {
        val found = session.method == Method.GET && session.uri == path &&
            session.headers["host"] == "$ip:$listeningPort"
        if (found) reached.value = true
        return newFixedLengthResponse(
            if (found) Response.Status.OK else Response.Status.NOT_FOUND,
            "text/html; charset=utf-8", if (found) PAGE else ""
        ).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'")
        }
    }

    private companion object {
        const val PAGE = """<!doctype html><html lang="zh-CN"><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1"><title>镜屿投屏 · 连接测试</title>
        <style>body{font:17px/1.75 system-ui;color:#d2e2f5;background:#0a1a32;margin:14vh auto;padding:0 8%;max-width:30em}
        b{color:#73dfc0}h1{font-size:28px;color:white}</style>
        <b>镜屿投屏　/　网络诊断</b><h1>这台设备可以访问电视</h1>
        <p>请打开控制中心，在「屏幕镜像」或声音输出列表中查找电视名称。</p>
        <p>这次测试只检查了网页连接。若列表里没有电视，请在电视上刷新设备广播，确认路由器允许局域网组播，并检查 VPN 设置。</p>
        <p>按电视返回键即可关闭测试。</p></html>"""
    }
}
