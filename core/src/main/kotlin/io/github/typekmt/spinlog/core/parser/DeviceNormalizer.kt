package io.github.typekmt.spinlog.core.parser

import io.github.typekmt.spinlog.core.model.DeviceFamily

object DeviceNormalizer {
    fun normalize(platformRaw: String?): DeviceFamily {
        val p = platformRaw?.trim()?.lowercase().orEmpty()
        if (p.isEmpty()) return DeviceFamily.OTHER
        return when {
            "playstation" in p || "ps4" in p || "ps5" in p || "scei" in p -> DeviceFamily.PLAYSTATION
            "android_tv" in p || "smart_tv" in p || "sony_tv" in p || "aftmm" in p || "chromecast" in p || "firetv" in p || "tizen" in p -> DeviceFamily.TV
            "android" in p -> DeviceFamily.ANDROID
            "ios" in p || "iphone" in p || "ipad" in p -> DeviceFamily.IOS
            "windows" in p -> DeviceFamily.WINDOWS
            "os x" in p || "macos" in p || "macintosh" in p -> DeviceFamily.MAC
            "linux" in p -> DeviceFamily.LINUX
            "web" in p || "chrome" in p || "firefox" in p || "safari" in p || "edge" in p -> DeviceFamily.WEB
            else -> DeviceFamily.OTHER
        }
    }
}
