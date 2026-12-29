package `fun`.asogi.utatomo

import `fun`.asogi.utatomo.update.*
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.*
import org.junit.rules.TemporaryFolder
import java.io.*
import java.security.*
import java.util.Base64
import java.util.zip.*

class UpdateEngineTest {
    @get:Rule val temp=TemporaryFolder()
    private val old=File("build/outputs/apk/debug/app-debug.apk")
    private val new=File("build/outputs/apk/deltaTestTarget/app-deltaTestTarget.apk")
    private val patch=File("build/delta/assets/device.patch")

    @Test fun actualSignedApkRestoredByteForByte() {
        val result=temp.newFile()
        BinaryPatcher.apply(old,patch,result,new.length(),new.sha256())
        assertTrue(patch.length()<new.length())
        new.inputStream().use { expected ->
            result.inputStream().use { actual ->
                while (true) {
                    val block=expected.readNBytes(65536)
                    assertArrayEquals(block,actual.readNBytes(65536))
                    if (block.isEmpty()) break
                }
            }
        }
        assertEquals(new.sha256(),result.sha256())
    }
    @Test fun corruptPatchAndOverflowNeverReplaceGoodFile() {
        val result=temp.newFile().apply { writeText("good") }
        val malformed=temp.newFile()
        val header=patch.inputStream().use { it.readNBytes(89) }
        malformed.outputStream().use {
            it.write(header)
            DataOutputStream(GZIPOutputStream(it)).use { data ->
                data.writeByte(1); data.writeInt(128); data.writeLong(Long.MAX_VALUE)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { BinaryPatcher.apply(old,malformed,result,new.length(),new.sha256()) }
        assertThrows(IllegalArgumentException::class.java) { BinaryPatcher.apply(old,patch,result,new.length()+1,new.sha256()) }
        assertEquals("good",result.readText())
    }
    private val keys by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair() }
    private fun manifest(name: String="app.apk",tamper: Boolean=false,version: String="1.0.1",
                         delta: String="utatomo-10000-10001.utapatch"): ByteArray {
        val sha="a".repeat(64)
        val raw="""{"format":"utatomo-android/1","package":"fun.asogi.utatomo","versionCode":10001,"versionName":"$version",
            "certificate":"$sha","apk":{"name":"$name","size":7000,"sha256":"$sha"},
            "patch":{"name":"$delta","size":900,"sha256":"$sha","baseVersion":10000,"baseSha256":"$sha"}}""".toByteArray()
        val signature=Signature.getInstance("SHA256withRSA").run { initSign(keys.private); update(raw); sign() }
        if (tamper) raw[2]=0
        return JsonObject().apply {
            addProperty("payload",Base64.getEncoder().encodeToString(raw))
            addProperty("signature",Base64.getEncoder().encodeToString(signature))
        }.toString().toByteArray()
    }
    @Test fun signedManifestRejectsDowngradeTraversalAndTampering() {
        val key=keys.public.encoded
        val valid=manifest()
        assertEquals(10001L,verifyManifest(valid,key,10000).code)
        for (installed in listOf(10001L,10002L))
            assertThrows(IllegalArgumentException::class.java) { verifyManifest(valid,key,installed) }
        assertThrows(IllegalArgumentException::class.java) { verifyManifest(manifest("../app.apk"),key,0) }
        assertThrows(IllegalArgumentException::class.java) { verifyManifest(manifest(tamper=true),key,0) }
    }
    @Test fun releaseNamesAreBoundToVersionAndCannotEscapeDownloadDirectory() {
        val key=keys.public.encoded
        val apk="Utatomo-1.0.1-android-universal.apk"
        val release=verifyManifest(manifest(apk),key,10000)
        assertEquals(apk,release.apk.name)
        assertEquals("utatomo-10000-10001.utapatch",release.patch!!.file.name)
        assertEquals("utatomo-10001.apk",verifyManifest(manifest("utatomo-10001.apk"),key,10000).apk.name)
        for (version in listOf("1.0.1-..","1.0.1-x..y","1.0.1/abc","1.0.1?x","1.0.1%2f","1.0.1-"+"x".repeat(100))) {
            assertThrows(IllegalArgumentException::class.java) {
                verifyManifest(manifest("Utatomo-$version-android-universal.apk",version=version),key,10000)
            }
        }
        for (bad in listOf("../$apk","..\\\\$apk","$apk.apk","a.b.apk","$apk?x","Utatomo-1.0.0-android-universal.apk"))
            assertThrows(IllegalArgumentException::class.java) { verifyManifest(manifest(bad),key,10000) }
        for (bad in listOf("../p.utapatch","a/b.utapatch","p..utapatch","p.apk","x%20y.utapatch"))
            assertThrows(IllegalArgumentException::class.java) { verifyManifest(manifest(apk,delta=bad),key,10000) }
    }
    @Test fun proxyFailureOnConnectionOrVerificationRestartsDirect() {
        for (failure in listOf(IOException(),IllegalArgumentException())) {
            val calls=mutableListOf<String>()
            val result=sources("auto","app.apk") { url ->
                calls.add(url)
                if (calls.size==1) throw failure
                "ok"
            }
            assertEquals("ok",result)
            assertEquals("https://gh-proxy.org/"+calls.last(),calls.first())
        }
        for (mode in listOf("mirror","github")) {
            var count=0
            assertThrows(IOException::class.java) { sources(mode,"app.apk") { count++; throw IOException() } }
            assertEquals(1,count)
        }
    }
    @Test fun incompatibleBaseRequiresFullConfirmation() {
        val file=temp.newFile().apply { writeText("base") }
        val r=Release(3,"","",Asset("app.apk",100,""),Delta(Asset("p",50,""),2,file.sha256()))
        assertTrue(offer(r,2,file) is Offer.Patch)
        assertEquals(100L,(offer(r,1,file) as Offer.ConfirmFull).bytes)
        file.writeText("new")
        assertTrue(offer(r,2,file) is Offer.ConfirmFull)
    }
}
