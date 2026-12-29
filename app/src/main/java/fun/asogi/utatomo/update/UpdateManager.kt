package `fun`.asogi.utatomo.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.google.gson.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.*
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit

private const val LATEST="https://github.com/AsaMisogi/Utatomo-Lyrics-Android/releases/latest/download/"
private const val PROXY="https://gh-proxy.org/"
private const val REPO_PACKAGE="fun.asogi.utatomo"
const val RELEASES="https://github.com/AsaMisogi/Utatomo-Lyrics-Android/releases"
data class Asset(val name: String,val size: Long,val sha256: String)
data class Delta(val file: Asset,val version: Long,val base: String)
data class Release(val code: Long,val name: String,val certificate: String,val apk: Asset,val patch: Delta?)
sealed interface Offer {
    val release: Release
    data class Patch(override val release: Release,val bytes: Long): Offer
    data class ConfirmFull(override val release: Release,val bytes: Long,val reason: String): Offer
    data class Ready(override val release: Release,val apk: File): Offer
}

// 只签 payload 的原始 UTF-8 字节，避免跨语言 JSON 重排。下载路径只能由固定前缀与安全文件名构造。
internal fun verifyManifest(bytes: ByteArray,der: ByteArray,current: Long): Release {
    require(bytes.size in 1..65536)
    val envelope=JsonParser.parseString(bytes.decodeToString(throwOnInvalidSequence=true)).asJsonObject
    fun decode(k: String)=Base64.getDecoder().decode(envelope[k].asString)
    val payload=decode("payload")
    val key=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(der))
    require(Signature.getInstance("SHA256withRSA").run { initVerify(key); update(payload); verify(decode("signature")) }) {
        "更新清单验签失败"
    }
    val j=JsonParser.parseString(payload.decodeToString(throwOnInvalidSequence=true)).asJsonObject
    require(j["format"].asString=="utatomo-android/1" && j["package"].asString==REPO_PACKAGE)
    fun JsonObject.sha(k: String)=get(k).asString.also { require(it.matches(Regex("[0-9a-f]{64}"))) }
    fun JsonObject.number(k: String)=get(k).asString.toLong().also { require(it>0) }
    val code=j.number("versionCode")
    require(code in (current+1)..2100000000L) { "版本不是更高版本" }
    val version=j["versionName"].asString
    fun asset(a: JsonObject,ext: String): Asset {
        val name=a["name"].asString
        // 旧文件名不带点；只允许正式 APK 在与清单一致的版本号中使用点。
        val universal=ext=="apk" && name.length<=100 &&
            name=="Utatomo-$version-android-universal.apk" &&
            version.matches(Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[a-z0-9-]+(?:\.[a-z0-9-]+)*)?"""))
        require(universal || name.matches(Regex("[a-zA-Z0-9_-]{1,96}\\.$ext")))
        return Asset(name,a.number("size").also { require(it<=MAX_APK) },a.sha("sha256"))
    }
    val patch=j.getAsJsonObject("patch")?.let {
        Delta(asset(it,"utapatch"),it.number("baseVersion").also { base -> require(base<code) },it.sha("baseSha256"))
    }
    return Release(code,version,j.sha("certificate"),asset(j["apk"].asJsonObject,"apk"),patch)
}

internal fun <T> sources(mode: String, name: String, attempt: (String)->T): T {
    val prefixes=when(mode) {
        "auto" -> listOf(PROXY,"")
        "github" -> listOf("")
        "mirror" -> listOf(PROXY)
        else -> error("未知下载源")
    }
    for ((i,prefix) in prefixes.withIndex()) {
        try { return attempt(prefix+LATEST+name) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (i==prefixes.lastIndex) throw e }
    }
    error("没有可用下载源")
}
internal fun offer(release: Release,installed: Long,base: File): Offer {
    val p=release.patch
    if (p==null || p.version!=installed || p.file.size>=release.apk.size)
        return Offer.ConfirmFull(release,release.apk.size,"没有适配此版本的较小补丁")
    if (base.sha256()!=p.base) return Offer.ConfirmFull(release,release.apk.size,"本机安装包与补丁基线不一致")
    return Offer.Patch(release,p.file.size)
}

@Suppress("DEPRECATION")
internal fun PackageInfo.code()=if (Build.VERSION.SDK_INT>=28) longVersionCode else versionCode.toLong()
@Suppress("DEPRECATION")
internal fun PackageInfo.cert(): String {
    val signer=if (Build.VERSION.SDK_INT>=28) signingInfo?.apkContentsSigners else signatures
    return MessageDigest.getInstance("SHA-256").digest(requireNotNull(signer?.singleOrNull()).toByteArray()).hex()
}
@Suppress("DEPRECATION")
internal val certFlags get()=if (Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
internal fun Context.validate(file: File,r: Release) {
    val local=packageManager.getPackageInfo(packageName,certFlags)
    val archive=requireNotNull(packageManager.getPackageArchiveInfo(file.path,certFlags))
    require(archive.packageName==packageName && archive.packageName==REPO_PACKAGE)
    require(archive.code()==r.code && archive.code()>local.code() && archive.versionName==r.name)
    require(archive.cert()==local.cert() && r.certificate==local.cert())
    require(file.length()==r.apk.size && file.sha256()==r.apk.sha256)
}

class UpdateManager(private val context: Context) {
    private val lock=Mutex()
    private val http=OkHttpClient.Builder().connectTimeout(5,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followSslRedirects(false).followRedirects(false).build()
    private val base get()=File(context.applicationInfo.sourceDir)
    private val installed get()=context.packageManager.getPackageInfo(context.packageName,certFlags)
    private val dir get()=File(context.cacheDir,"updater").apply { mkdirs() }
    private var verified: Release?=null
    private var selectedSource="auto"

    // 镜像、GitHub 的 CDN 只允许 HTTPS 跳转。每次尝试独立打开输出流，绝不接续另一来源的半包。
    private fun transfer(url: String,dst: OutputStream,limit: Long,job: Job,progress: (Float)->Unit = {}) {
        var request=Request.Builder().url(url).build()
        repeat(6) {
            job.ensureActive()
            http.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    val next=requireNotNull(request.url.resolve(requireNotNull(response.header("Location"))))
                    require(next.isHttps && next.port==443 && next.username.isEmpty() && next.password.isEmpty())
                    val host=next.host
                    val mirror=url.startsWith(PROXY)
                    require(if (mirror) host=="gh-proxy.org" || host.endsWith(".gh-proxy.org")
                        else host=="github.com" || host.endsWith(".githubusercontent.com")) { "更新源重定向越界" }
                    request=request.newBuilder().url(next).build()
                } else {
                    val body=response.body ?: throw IOException()
                    if (response.code!=200 || body.contentLength()>limit) throw IOException()
                    val input=body.byteStream()
                    val buf=ByteArray(65536)
                    var count=0L
                    while (true) {
                        job.ensureActive()
                        val n=input.read(buf)
                        if (n<0) break
                        count+=n
                        require(count<=limit)
                        dst.write(buf,0,n)
                        progress(count.toFloat()/limit)
                    }
                    return
                }
            }
        }
        throw IOException("重定向次数超限")
    }
    val development get()=context.packageName.endsWith(".debug")

    // 开发包只读公开标签，不把未签名的发布信息送入正式包下载或安装流程。
    suspend fun latestTag(): String = withContext(Dispatchers.IO) {
        val bytes=ByteArrayOutputStream()
        transfer("https://api.github.com/repos/AsaMisogi/Utatomo-Lyrics-Android/releases/latest",
            bytes,262144,coroutineContext.job)
        JsonParser.parseString(bytes.toString("UTF-8")).asJsonObject["tag_name"].asString.take(80)
    }
    suspend fun check(mode: String): Offer = withContext(Dispatchers.IO) {
        lock.withLock {
            verified=null
            val info=installed
            val key=context.assets.open("update-public.der").use { it.readBytes() }
            val r=sources(mode,"update-android.json") { url ->
                val bytes=ByteArrayOutputStream()
                transfer(url,bytes,65536,coroutineContext.job)
                verifyManifest(bytes.toByteArray(),key,info.code()).also {
                    require(info.packageName==REPO_PACKAGE && it.certificate==info.cert())
                }
            }
            selectedSource=mode
            verified=r
            offer(r,info.code(),base)
        }
    }
    // 全量需要显式传入已展示给用户的字节数，补丁失败只能返回新的确认请求。
    suspend fun download(request: Offer,confirmedBytes: Long?=null,progress: (Float)->Unit = {}): Offer = withContext(Dispatchers.IO) {
        lock.withLock {
            val r=requireNotNull(verified)
            require(request.release==r && request !is Offer.Ready)
            val job=coroutineContext.job
            val patch=request is Offer.Patch
            if (patch) {
                val actual=offer(r,installed.code(),base)
                if (actual !is Offer.Patch) return@withLock actual
            } else require(confirmedBytes==r.apk.size)
            val target=File(dir,r.apk.name)
            val asset=if (patch) requireNotNull(r.patch).file else r.apk
            try {
                sources(selectedSource,asset.name) { url ->
                    val tmp=File.createTempFile("receive-",".part",dir)
                    val output=File.createTempFile("checked-",".apk",dir)
                    try {
                        tmp.outputStream().use { transfer(url,it,asset.size,job,progress) }
                        require(tmp.length()==asset.size && tmp.sha256 { job.ensureActive() }==asset.sha256)
                        if (patch) BinaryPatcher.apply(base,tmp,output,r.apk.size,r.apk.sha256) { job.ensureActive() }
                        else Files.move(tmp.toPath(),output.toPath(),REPLACE_EXISTING)
                        context.validate(output,r)
                        job.ensureActive()
                        Files.move(output.toPath(),target.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
                        Offer.Ready(r,target)
                    } finally { tmp.delete(); output.delete() }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!patch) throw e
                Offer.ConfirmFull(r,r.apk.size,"补丁下载、合成或校验失败，是否改下完整包？")
            }
        }
    }
    suspend fun install(ready: Offer.Ready): InstallState = withContext(Dispatchers.IO) {
        lock.withLock {
            require(ready.release==verified && ready.apk==File(dir,ready.release.apk.name))
            installVerified(context,ready)
        }
    }
}
