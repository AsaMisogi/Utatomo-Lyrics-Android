package `fun`.asogi.utatomo.update

import `fun`.asogi.utatomo.core.backup.Profile

// 仅解释 Windows 更新源偏好；不将 Windows 包地址、启动参数或镜像配置用作 Android 更新地址。
enum class DesktopSource { AUTO, MIRROR, GITHUB }

val Profile.desktopSource: DesktopSource get() {
    val value = updates?.get("source")
    return when (value?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString) {
        "mirror" -> DesktopSource.MIRROR
        "github" -> DesktopSource.GITHUB
        else -> DesktopSource.AUTO
    }
}
