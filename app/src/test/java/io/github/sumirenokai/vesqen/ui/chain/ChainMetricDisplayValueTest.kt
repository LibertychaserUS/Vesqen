package io.github.sumirenokai.vesqen.ui.chain

import io.github.sumirenokai.vesqen.telemetry.TelemetryMetricCatalog
import io.github.sumirenokai.vesqen.telemetry.TelemetryReading
import org.junit.Assert.assertEquals
import org.junit.Test

/** #416 L-8: the dashboard showed the container "flac" beside the codec label "FLAC". */
class ChainMetricDisplayValueTest {
    @Test
    fun theContainerReadsInCapitalsLikeTheCodecLabel() {
        assertEquals(
            "FLAC",
            chainMetricDisplayValue(TelemetryMetricCatalog.SOURCE_CONTAINER, TelemetryReading.Text("flac"), "flac"),
        )
    }

    @Test
    fun anUnavailableContainerKeepsItsLabel() {
        assertEquals("Unavailable", chainMetricDisplayValue(TelemetryMetricCatalog.SOURCE_CONTAINER, null, "Unavailable"))
    }

    @Test
    fun otherTextMetricsKeepTheirCase() {
        assertEquals(
            "c2.android.flac.decoder",
            chainMetricDisplayValue(
                TelemetryMetricCatalog.DECODER_NAME,
                TelemetryReading.Text("c2.android.flac.decoder"),
                "c2.android.flac.decoder",
            ),
        )
    }
}
