package github.xzynine.checkupdata

import github.xzynine.checkupdata.asset.AssetSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssetSpecTest {
    private val androidSpec =
        AssetSpec(
            contentTypes = listOf("application/vnd.android.package-archive"),
            nameSuffixes = listOf(".apk"),
            excludedNameTokens = listOf("debug"),
            abis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"),
        )

    @Test
    fun picksAbiInDevicePriorityOrder() {
        val assets =
            listOf(
                asset("app-x86_64-release.apk"),
                asset("app-armeabi-v7a-release.apk"),
                asset("app-arm64-v8a-release.apk"),
            )
        assertEquals("app-arm64-v8a-release.apk", androidSpec.select(assets)?.name)
        val noArm64 = assets.filter { !it.name.contains("arm64") }
        assertEquals("app-armeabi-v7a-release.apk", androidSpec.select(noArm64)?.name)
    }

    @Test
    fun fallsBackToUniversalPackage() {
        val assets = listOf(asset("app-x86_64-release.apk"), asset("app-universal-release.apk"))
        val armSpec = androidSpec.copy(abis = listOf("arm64-v8a"))
        assertEquals("app-universal-release.apk", armSpec.select(assets)?.name)
    }

    @Test
    fun excludesDebugAndWrongContentTypeAndNotUploaded() {
        val assets =
            listOf(
                asset("app-arm64-v8a-debug.apk"),
                asset("app-arm64-v8a-release.apk", contentType = "application/octet-stream"),
                asset("app-arm64-v8a-release.apk", state = "starter"),
                asset("app-universal-release.apk"),
            )
        assertEquals("app-universal-release.apk", androidSpec.select(assets)?.name)
    }

    @Test
    fun noMatchReturnsNull() {
        assertNull(androidSpec.select(listOf(asset("mapping.txt", contentType = "text/plain"))))
        assertNull(androidSpec.select(emptyList()))
    }

    @Test
    fun productIsolation() {
        val spec = androidSpec.copy(product = "core", productMarkers = listOf("core", "comic"))
        val assets =
            listOf(
                asset("legado-3.26.34-comic-arm64-v8a.apk"),
                asset("legado-3.26.34-core-arm64-v8a.apk"),
            )
        assertEquals("legado-3.26.34-core-arm64-v8a.apk", spec.select(assets)?.name)
        val comicSpec = spec.copy(product = "comic")
        assertEquals("legado-3.26.34-comic-arm64-v8a.apk", comicSpec.select(assets)?.name)
    }

    @Test
    fun untaggedLegacyAssetsRemainSelectable() {
        val spec = androidSpec.copy(product = "core", productMarkers = listOf("core", "comic"))
        assertEquals("app-arm64-v8a-release.apk", spec.select(listOf(asset("app-arm64-v8a-release.apk")))?.name)
    }

    @Test
    fun msixSpecRejectsApkAndCertificate() {
        val msix =
            AssetSpec(
                contentTypes = listOf("application/vnd.ms-appx", "application/octet-stream"),
                nameSuffixes = listOf(".msix"),
                excludedNameTokens = listOf("debug"),
            )
        val assets =
            listOf(
                asset("app-universal-release.apk"),
                asset("msix-signing.cer", contentType = "application/x-x509-ca-cert"),
                asset("NotifyRelay.msix", contentType = "application/octet-stream"),
            )
        assertEquals("NotifyRelay.msix", msix.select(assets)?.name)
        assertNull(msix.select(assets.filter { it.name != "NotifyRelay.msix" }))
    }

    @Test
    fun hasCompatibleAssetReflectsSelection() {
        val good = release("v1.0.0", assets = listOf(asset("app-arm64-v8a-release.apk")))
        val bad = release("v1.1.0", assets = listOf(asset("app.dmg", contentType = "application/octet-stream")))
        assertTrue(androidSpec.hasCompatibleAsset(good))
        assertFalse(androidSpec.hasCompatibleAsset(bad))
    }
}
