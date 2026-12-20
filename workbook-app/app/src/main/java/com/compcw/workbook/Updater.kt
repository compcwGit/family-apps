package com.compcw.workbook

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Releases(workbook-app-<번호>)에서 더 높은 번호의 APK가 있는지 보고 내려받아 설치 화면을 연다. */
object Updater {
    private const val TAG_PREFIX = "workbook-app-"
    private const val ASSET = "workbook-app.apk"

    data class Info(val code: Int, val url: String)

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        return c
    }

    /** 새 버전이 있으면 정보를, 없으면 null. 네트워크 작업이라 백그라운드에서 호출. */
    fun check(): Info? {
        val c = open("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=30")
        val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        var best: Info? = null
        for (i in 0 until arr.length()) {
            val rel = arr.getJSONObject(i)
            val tag = rel.getString("tag_name")
            if (!tag.startsWith(TAG_PREFIX)) continue
            val code = tag.removePrefix(TAG_PREFIX).toIntOrNull() ?: continue
            val assets = rel.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.getString("name") == ASSET && (best == null || code > best.code)) {
                    best = Info(code, a.getString("browser_download_url"))
                }
            }
        }
        return best?.takeIf { it.code > BuildConfig.VERSION_CODE }
    }

    fun download(ctx: Context, info: Info): File {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
        val f = File(dir, ASSET)
        val c = open(info.url)
        c.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return f
    }

    /** 설치 화면을 연다. '알 수 없는 앱 설치' 허용이 없으면 그 설정 화면을 먼저 열고 false. */
    fun install(ctx: Context, apk: File): Boolean {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }
}
