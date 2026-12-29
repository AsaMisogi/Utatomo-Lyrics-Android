package `fun`.asogi.utatomo.update

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

internal const val MAX_APK=1L shl 30
internal fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
internal fun File.sha256(checkpoint: ()->Unit = {}): String {
    val hash=MessageDigest.getInstance("SHA-256")
    val buf=ByteArray(65536)
    inputStream().use { input ->
        while (true) {
            checkpoint()
            val n=input.read(buf)
            if (n<0) break
            hash.update(buf,0,n)
        }
    }
    return hash.digest().hex()
}

// 头部大端：魔数、基线长度、目标长度、两份原始 SHA256；gzip 内每条指令为
// type:u8 + length:u32 + (DATA 字节或 COPY 的 u64 偏移)。任何失败都不发布半份 APK。
object BinaryPatcher {
    fun apply(base: File, patch: File, target: File, size: Long, digest: String, checkpoint: ()->Unit = {}) {
        require(target.canonicalFile !in setOf(base.canonicalFile,patch.canonicalFile))
        require(size in 1..MAX_APK && base.length() in 1..MAX_APK && patch.length() in 90..MAX_APK)
        val tmp=File.createTempFile("apply-",".apk",target.absoluteFile.parentFile)
        try {
            DataInputStream(patch.inputStream().buffered()).use { header ->
                fun bytes(n: Int)=ByteArray(n).also(header::readFully)
                require(bytes(9).decodeToString()=="UTAPATCH1")
                val oldSize=header.readLong()
                require(oldSize==base.length() && header.readLong()==size)
                require(bytes(32).hex()==base.sha256(checkpoint) && bytes(32).hex()==digest)
                val hash=MessageDigest.getInstance("SHA-256")
                val buf=ByteArray(65536)
                DataInputStream(GZIPInputStream(header,32768)).use { input ->
                    RandomAccessFile(base,"r").use { old ->
                        FileOutputStream(tmp).use { out ->
                            var remaining=size
                            var commands=0
                            while (remaining>0) {
                                require(++commands<=2_000_000)
                                val type=input.readUnsignedByte()
                                var count=input.readInt()
                                require(type in 0..1 && count.toLong() in 1..remaining)
                                if (type==1) {
                                    val offset=input.readLong()
                                    require(offset>=0 && offset<=oldSize-count)
                                    old.seek(offset)
                                }
                                while (count>0) {
                                    checkpoint()
                                    val n=minOf(count,buf.size)
                                    if (type==1) old.readFully(buf,0,n) else input.readFully(buf,0,n)
                                    hash.update(buf,0,n)
                                    out.write(buf,0,n)
                                    remaining-=n; count-=n
                                }
                            }
                            require(input.read()==-1 && hash.digest().hex()==digest)
                            out.fd.sync()
                        }
                    }
                }
            }
            checkpoint()
            Files.move(tmp.toPath(),target.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
}
