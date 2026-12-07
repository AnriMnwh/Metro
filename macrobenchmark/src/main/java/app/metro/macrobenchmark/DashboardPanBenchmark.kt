package app.metro.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Frame timing while LB/RB cross every pane and the D-pad sweeps the dashboard strip. */
@RunWith(AndroidJUnit4::class)
class DashboardPanBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test
    fun panPanes() = rule.measureRepeated(
        packageName = TARGET,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(),
        iterations = 5,
        setupBlock = { openMetroHome() },
    ) {
        panDashboard()
    }
}
