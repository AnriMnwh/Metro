package app.metro.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Frame timing while paging (L2/R2) and walking (D-pad) "Games & apps" with 110+ entries (:benchstub installed). */
@RunWith(AndroidJUnit4::class)
class CollectionScrollBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test
    fun pageAndWalk() = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = 5,
        setupBlock = {
            openMetroHome()
            openCollection()
        },
    ) {
        scrollCollection()
    }
}
