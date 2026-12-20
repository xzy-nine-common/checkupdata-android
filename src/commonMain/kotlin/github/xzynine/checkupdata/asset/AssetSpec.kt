package github.xzynine.checkupdata.asset

import github.xzynine.checkupdata.model.ReleaseInfo

/**
 * 平台资产规格。
 *
 * 描述本平台可安装的发行资产应满足的内容类型、名称后缀、ABI 与产品标记；
 * 检查与下载共用同一份规格，选择算法完全位于公共源集。
 *
 * @property contentTypes 允许的内容类型；空表示不限
 * @property nameSuffixes 允许的名称后缀，任意一个命中即可；空表示不限
 * @property excludedNameTokens 名称中包含任一标记的资产被排除，比较忽略大小写
 * @property abis 设备支持的 ABI 优先级顺序；空表示不按 ABI 区分
 * @property universalMarkers 名称中标记通用包的词，命中时视为无 ABI 资产
 * @property product 当前产品标记；为 null 时不按产品区分
 * @property productMarkers 发行资产可能携带的全部产品标记，资产名形如 `-<标记>-`
 * @property requireUploadedState 是否要求资产 state 为 uploaded
 */
data class AssetSpec(
    val contentTypes: List<String> = emptyList(),
    val nameSuffixes: List<String> = emptyList(),
    val excludedNameTokens: List<String> = emptyList(),
    val abis: List<String> = emptyList(),
    val universalMarkers: List<String> = listOf("universal", "noarch"),
    val product: String? = null,
    val productMarkers: List<String> = emptyList(),
    val requireUploadedState: Boolean = true,
) {
    /**
     * 从发行资产中选出本平台要下载的那一个。
     *
     * 依次过滤状态、内容类型、名称后缀与排除标记，再按产品标记隔离、按 ABI 优先级精确匹配，
     * 最后回退到通用包；没有命中返回 null。
     */
    fun select(assets: List<ReleaseInfo.ReleaseAsset>): ReleaseInfo.ReleaseAsset? {
        var candidates =
            assets.filter { asset ->
                val name = asset.name.lowercase()
                val stateOk = !requireUploadedState || asset.state.equals("uploaded", ignoreCase = true)
                val typeOk = contentTypes.isEmpty() || contentTypes.any { it.equals(asset.contentType, ignoreCase = true) }
                val suffixOk = nameSuffixes.isEmpty() || nameSuffixes.any { name.endsWith(it.lowercase()) }
                val excluded = excludedNameTokens.any { name.contains(it.lowercase()) }
                stateOk && typeOk && suffixOk && !excluded
            }
        if (product != null) {
            val tagged = candidates.filter { releaseProduct(it.name) != null }
            if (tagged.isNotEmpty()) {
                candidates = tagged.filter { releaseProduct(it.name).equals(product, ignoreCase = true) }
            }
        }
        if (candidates.isEmpty()) return null
        if (abis.isEmpty()) return candidates.first()
        for (preferred in abis) {
            val abi = normalizeAbi(preferred)
            val matching = candidates.filter { asset -> !isUniversal(asset.name) && detectAbi(asset.name) == abi }
            if (matching.isNotEmpty()) return matching.first()
        }
        return candidates.firstOrNull { asset -> isUniversal(asset.name) || detectAbi(asset.name) == null }
    }

    /** 发行版本是否至少包含一个本平台兼容资产。 */
    fun hasCompatibleAsset(release: ReleaseInfo): Boolean = select(release.assets) != null

    private fun releaseProduct(name: String): String? =
        productMarkers.firstOrNull { marker -> name.contains("-" + marker + "-", ignoreCase = true) }

    private fun isUniversal(name: String): Boolean = universalMarkers.any { marker -> name.contains(marker, ignoreCase = true) }

    private fun detectAbi(name: String): String? =
        ABI_ALIASES.firstOrNull { (_, aliases) -> aliases.any { alias -> name.contains(alias, ignoreCase = true) } }?.first

    private fun normalizeAbi(preferred: String): String {
        val lower = preferred.lowercase()
        return ABI_ALIASES.firstOrNull { (abi, aliases) -> abi == lower || aliases.any { it == lower } }?.first ?: lower
    }

    private companion object {
        /** 更具体的 ABI 排在前面，避免 x86 抢先匹配 x86_64。 */
        val ABI_ALIASES: List<Pair<String, List<String>>> =
            listOf(
                "arm64-v8a" to listOf("arm64-v8a", "arm64", "aarch64"),
                "armeabi-v7a" to listOf("armeabi-v7a", "armeabi", "armv7"),
                "x86_64" to listOf("x86_64", "x64", "amd64"),
                "x86" to listOf("x86", "i386", "i686"),
            )
    }
}
