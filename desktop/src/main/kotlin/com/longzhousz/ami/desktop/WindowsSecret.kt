package com.longzhousz.ami.desktop

import com.longzhousz.ami.data.AccountSecret
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** DPAPI's default scope is the signed-in Windows user. Plaintext never touches the filesystem. */
internal class WindowsSecret(
    path: Path,
) : AccountSecret {
    private val file = path.toAbsolutePath().normalize()

    override fun configured() = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)

    @Synchronized override fun read(): String? {
        if (!configured()) return null
        check(Platform.isWindows()) { "请在 Windows 上使用受保护的登录信息" }
        require(Files.size(file) in 1..131_072L)
        val decoded = Crypt32Util.cryptUnprotectData(Files.readAllBytes(file), WinCrypt.CRYPTPROTECT_UI_FORBIDDEN)
        return try {
            decoded.decodeToString(throwOnInvalidSequence = true)
        } finally {
            decoded.fill(0)
        }
    }

    @Synchronized override fun save(value: String) {
        if (value.isBlank()) {
            Files.deleteIfExists(file)
            return
        }
        check(Platform.isWindows()) { "请在 Windows 上保存登录信息" }
        val bytes = value.encodeToByteArray()
        val encrypted =
            try {
                require(bytes.size <= 65_536)
                Crypt32Util.cryptProtectData(bytes, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN)
            } finally {
                bytes.fill(0)
            }
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, "ami-secret-", ".tmp")
        try {
            Files.write(temp, encrypted)
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
