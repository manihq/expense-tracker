plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.performance.guard)
}

// Function-level performance regression checks (github.com/manihq/performance-guard).
// Off by default: builds are byte-for-byte unchanged. With -PperformanceGuard=true the
// @PerformanceGuard functions in the debug variant are timed while the unit tests run, and
// performanceGuardCheck compares the percentiles with performance-baseline.json.
performanceGuard {
    variants.set(setOf("debug"))
    // A function fails only when a percentile grows by more than its threshold AND by more
    // than the noise floor. GitHub-hosted runners differ in speed by up to ~4x from one machine
    // to the next, so the floor is set to catch real regressions (an accidental O(n²), a
    // regex that backtracks, work moved onto a hot path), not single-digit-percent drift.
    thresholds.set(mapOf("p50" to 0.30, "p95" to 0.50))
    minimumSamples.set(30)
    noiseFloorMillis.set(0.5)
}
