package com.envspoofer.app.model

import java.util.Random

/**
 * One segment of a human running pattern.
 *
 * [share] is the fraction of the total distance covered in this segment, and [speedScale] is the
 * relative speed for that distance share. The runtime normalizes the factors so the whole-run
 * average speed still equals the preset's configured average speed.
 */
data class RealSportSegment(
    val share: Float,
    val speedScale: Float,
)

data class RealSportPreset(
    val id: String,
    val name: String,
    val summary: String,
    val segments: List<RealSportSegment>,
)

/**
 * Common recreational/racing pacing patterns.  These are deliberately simplified shapes rather
 * than exact training plans: even pace, negative/positive splits, progressive runs, fast finish,
 * fartlek and run/walk alternation are standard patterns described by running coaches and race
 * pacing guides.
 */
object RealSportPresets {

    val all: List<RealSportPreset> = listOf(
        RealSportPreset(
            id = "even",
            name = "匀速跑",
            summary = "全程基本维持设定平均速度，波动最小",
            segments = listOf(RealSportSegment(1.0f, 1.0f)),
        ),
        RealSportPreset(
            id = "negative_2_1",
            name = "前慢后快 2:1",
            summary = "前 2/3 里程慢跑，最后 1/3 里程明显提速（适合 3 km 的前 2 km 慢、最后 1 km 加速）",
            segments = listOf(
                RealSportSegment(0.667f, 0.88f),
                RealSportSegment(0.333f, 1.18f),
            ),
        ),
        RealSportPreset(
            id = "negative_split",
            name = "负分段",
            summary = "前半程保守，后半程逐步加快",
            segments = listOf(
                RealSportSegment(0.50f, 0.93f),
                RealSportSegment(0.50f, 1.07f),
            ),
        ),
        RealSportPreset(
            id = "progression",
            name = "渐进加速",
            summary = "把全程分成三段，逐段提升速度",
            segments = listOf(
                RealSportSegment(0.34f, 0.88f),
                RealSportSegment(0.33f, 0.99f),
                RealSportSegment(0.33f, 1.14f),
            ),
        ),
        RealSportPreset(
            id = "positive_split",
            name = "前快后慢",
            summary = "起跑阶段偏快，后半程逐渐回落",
            segments = listOf(
                RealSportSegment(0.35f, 1.10f),
                RealSportSegment(0.65f, 0.94f),
            ),
        ),
        RealSportPreset(
            id = "fast_finish",
            name = "冲刺收尾",
            summary = "大部分时间保持稳定，最后约 20% 里程提速",
            segments = listOf(
                RealSportSegment(0.78f, 0.94f),
                RealSportSegment(0.22f, 1.22f),
            ),
        ),
        RealSportPreset(
            id = "fartlek",
            name = "变速跑（法特莱克）",
            summary = "快慢交替，模拟随性变速跑",
            segments = listOf(
                RealSportSegment(0.15f, 1.12f),
                RealSportSegment(0.15f, 0.90f),
                RealSportSegment(0.20f, 1.10f),
                RealSportSegment(0.20f, 0.92f),
                RealSportSegment(0.15f, 1.15f),
                RealSportSegment(0.15f, 0.95f),
            ),
        ),
        RealSportPreset(
            id = "run_walk",
            name = "跑走结合",
            summary = "慢跑与快走交替，适合恢复跑/新手",
            segments = listOf(
                RealSportSegment(0.16f, 1.18f),
                RealSportSegment(0.09f, 0.58f),
                RealSportSegment(0.16f, 1.18f),
                RealSportSegment(0.09f, 0.58f),
                RealSportSegment(0.16f, 1.18f),
                RealSportSegment(0.09f, 0.58f),
                RealSportSegment(0.16f, 1.18f),
                RealSportSegment(0.09f, 0.58f),
            ),
        ),
    )

    val allIds: List<String> get() = all.map { it.id }
    val defaultIds: List<String> get() = allIds

    fun byId(id: String?): RealSportPreset? = all.firstOrNull { it.id == id }

    /**
     * The minimum and maximum normalized speed factors reachable by the selected presets.
     * This is used for automatic cadence-range suggestions; it intentionally ignores terrain and
     * finish-taper effects, which the runtime cadence planner handles separately.
     */
    fun relativeSpeedRange(ids: List<String>?): ClosedFloatingPointRange<Double> {
        val selected = sanitizeIds(ids).mapNotNull { byId(it) }
        var lo = Double.POSITIVE_INFINITY
        var hi = 0.0
        for (preset in selected) {
            val source = preset.segments
                .filter { it.share > 0f && it.speedScale > 0f }
                .ifEmpty { listOf(RealSportSegment(1f, 1f)) }
            val shareSum = source.sumOf { it.share.toDouble() }.coerceAtLeast(1.0e-6)
            val shares = source.map { it.share / shareSum }
            val rawSpeeds = source.map { it.speedScale.toDouble().coerceAtLeast(0.1) }
            val k = shares.indices.sumOf { shares[it] / rawSpeeds[it] }.coerceAtLeast(1.0e-6)
            for (raw in rawSpeeds) {
                val factor = raw * k
                lo = minOf(lo, factor)
                hi = maxOf(hi, factor)
            }
        }
        if (!lo.isFinite() || hi <= 0.0) return 0.9..1.1
        return lo..hi
    }

    fun sanitizeIds(ids: List<String>?): List<String> {
        val valid = ids.orEmpty()
            .mapNotNull { byId(it)?.id }
            .distinct()
        return valid.ifEmpty { defaultIds }
    }

    /**
     * Pick a pattern for this route session. The selection is stable for the whole session
     * because [seed] is derived from the route start timestamp.
     */
    fun pick(ids: List<String>? , seed: Long): RealSportPreset {
        val candidates = ids.orEmpty()
            .mapNotNull { byId(it) }
            .distinctBy { it.id }
            .ifEmpty { listOf(byId("even")!!) }
        return candidates[Random(seed).nextInt(candidates.size)]
    }
}
