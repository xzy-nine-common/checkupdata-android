package github.xzynine.checkupdata.version

import github.xzynine.checkupdata.asset.AssetSpec
import github.xzynine.checkupdata.model.ReleaseInfo
import io.github.z4kn4fein.semver.Version
import io.github.z4kn4fein.semver.toVersion

object VersionComparator {
    /**
     * 比较两个版本号；任一方无法解析时返回 null。
     */
    fun compareOrNull(
        currentVersion: String,
        targetVersion: String,
    ): Int? {
        val current = parseVersion(currentVersion) ?: return null
        val target = parseVersion(targetVersion) ?: return null
        return current.compareTo(target)
    }

    /**
     * 比较两个版本号；无法解析时按字符串比较，仅保留给不参与更新判断的排序调用。
     */
    fun compare(
        currentVersion: String,
        targetVersion: String,
    ): Int = compareOrNull(currentVersion, targetVersion) ?: currentVersion.compareTo(targetVersion)

    /** 目标版本是否严格高于当前版本；任一版本无法解析时返回 false。 */
    fun isNewer(
        currentVersion: String,
        targetVersion: String,
    ): Boolean {
        val result = compareOrNull(currentVersion, targetVersion) ?: return false
        return result < 0
    }

    /** 按规则过滤并排除草稿，返回本规则可参与候选的版本。 */
    fun filterReleasesByRule(
        releases: List<ReleaseInfo>,
        rule: VersionRule,
    ): List<ReleaseInfo> =
        when (rule) {
            VersionRule.STABLE -> releases.filter { !it.isPrerelease && !it.isDraft }
            VersionRule.LATEST -> releases.filter { !it.isDraft }
            VersionRule.PRERELEASE -> releases.filter { it.isPrerelease && !it.isDraft }
        }

    /** 按 prerelease 标志把非草稿发布分为正式与预发布两组。 */
    fun partitionByChannel(releases: List<ReleaseInfo>): ChannelPartition {
        val published = releases.filter { !it.isDraft }
        return ChannelPartition(
            official = published.filter { !it.isPrerelease },
            beta = published.filter { it.isPrerelease },
        )
    }

    /**
     * 选出高于当前版本且含兼容资产的最新发布。
     *
     * @param assetSpec 平台资产规格；为 null 时不做资产过滤
     */
    fun findLatestRelease(
        releases: List<ReleaseInfo>,
        currentVersion: String,
        rule: VersionRule,
        assetSpec: AssetSpec? = null,
    ): ReleaseInfo? =
        candidatesForRule(releases, rule, assetSpec)
            .filter { isNewer(currentVersion, it.version) }
            .maxWithOrNull(compareByReleaseVersion())

    /**
     * 取规则内版本最高的发布；无法解析版本号的发布不参与。
     *
     * @param assetSpec 平台资产规格；为 null 时不做资产过滤
     */
    fun getLatestReleaseInfo(
        releases: List<ReleaseInfo>,
        rule: VersionRule,
        assetSpec: AssetSpec? = null,
    ): ReleaseInfo? = candidatesForRule(releases, rule, assetSpec).maxWithOrNull(compareByReleaseVersion())

    private fun candidatesForRule(
        releases: List<ReleaseInfo>,
        rule: VersionRule,
        assetSpec: AssetSpec?,
    ): List<ReleaseInfo> {
        val candidates = filterReleasesByRule(releases, rule)
        return if (assetSpec != null) candidates.filter { assetSpec.hasCompatibleAsset(it) } else candidates
    }

    /** 规则内是否存在任何发布（不看版本号与资产）。 */
    fun hasReleaseForRule(
        releases: List<ReleaseInfo>,
        rule: VersionRule,
    ): Boolean = filterReleasesByRule(releases, rule).isNotEmpty()

    private fun compareByReleaseVersion(): Comparator<ReleaseInfo> =
        compareBy { release -> parseVersion(release.version) ?: Version(0, 0, 0) }

    internal fun parseVersion(version: String): Version? {
        var normalizedVersion = version.trim()
        if (normalizedVersion.startsWith("v", ignoreCase = true)) {
            normalizedVersion = normalizedVersion.substring(1)
        }
        return try {
            normalizedVersion.toVersion()
        } catch (e: Exception) {
            null
        }
    }

    data class ChannelPartition(
        val official: List<ReleaseInfo>,
        val beta: List<ReleaseInfo>,
    )
}