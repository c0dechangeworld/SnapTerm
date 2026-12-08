package talkingshell.core.persistence

import talkingshell.core.model.ComposePreset
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * compose 组合的文件存储：一行一条 TSV（[ComposePresetCodec]），每次增删立即落盘。
 *
 * 不依赖 `PropertiesComponent`：那是 IDE 退出时才 flush 的内存属性，调试重启、崩溃、
 * 强制结束进程都会把改动丢掉。这里每次写入都把内容 fsync 到磁盘再原子替换目标文件，
 * 因此进程何时结束都与数据无关；写入中途被打断也只会留下无用的临时文件，不会写坏正本。
 *
 * 写入失败会抛 [IOException] 而不是静默吞掉，由调用方决定如何提示用户。
 * 文件路径由调用方注入，便于在无 IDE 环境下做单测。
 */
class ComposePresetStore(
    private val storageFile: Path,
) {

    /** 文件是否已存在：区分「从未保存」与「删空了」，后者不能再被旧属性里的数据覆盖。 */
    fun exists(): Boolean = Files.exists(storageFile)

    /** 读回已保存的组合；文件不存在或内容损坏时返回空列表，不抛异常。 */
    fun load(): List<ComposePreset> = runCatching {
        if (!exists()) return emptyList()
        ComposePresetCodec.decode(Files.readString(storageFile, StandardCharsets.UTF_8))
    }.getOrDefault(emptyList())

    /** 覆盖写入；目录不存在时自动创建。只有完整写完并 fsync 成功才返回。 */
    @Throws(IOException::class)
    fun save(presets: List<ComposePreset>) {
        val parent = storageFile.parent
            ?: throw IOException("compose storage file has no parent: $storageFile")
        Files.createDirectories(parent)

        val bytes = ComposePresetCodec.encode(presets).toByteArray(StandardCharsets.UTF_8)
        val temporary = Files.createTempFile(parent, storageFile.fileName.toString(), ".tmp")
        try {
            FileChannel.open(temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                // 真正刷到磁盘：只 close 的话数据还停留在 OS 缓存里
                channel.force(true)
            }
            replaceAtomically(temporary)
            forceDirectory(parent)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun replaceAtomically(temporary: Path) {
        try {
            Files.move(
                temporary,
                storageFile,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary, storageFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun forceDirectory(parent: Path) {
        // macOS 不允许以 READ 打开目录，目录项 fsync 只能尽力而为；文件内容已经 force 过。
        runCatching {
            FileChannel.open(parent, StandardOpenOption.READ).use { it.force(true) }
        }
    }
}
