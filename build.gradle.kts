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
    // GitHub runners are noisy; these catch real slowdowns without flaking. A function fails
    // only when a percentile grows by more than its threshold AND by more than the noise floor.
    // Most guarded functions take tens of microseconds, so the floor is well below 1 ms.
    thresholds.set(mapOf("p50" to 0.25, "p95" to 0.35))
    minimumSamples.set(30)
    noiseFloorMillis.set(0.25)
}
