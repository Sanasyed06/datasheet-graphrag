package com.example.graphrag.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class PdfTextExtractorTest {

    @Test
    void extractsDatasheetWithPageMarkersAndWithoutRepeatedFooters() throws Exception {
        var pdf = new PdfTextExtractor().extract(Path.of("data", "S4098-0019_TrueAlarm_Analog_Sensors.pdf"));

        assertThat(pdf.pageCount()).isEqualTo(6);
        assertThat(pdf.title()).startsWith("TrueAlarm Analog Sensors");
        assertThat(pdf.text()).contains("[Page 1]", "[Page 6]", "4098-9714", "4098-9792", "UL 268");
        // The running footer is reported once in the header, not repeated on every page.
        assertThat(pdf.text().split("\\[Page 2]")[1]).doesNotContain("Document header/footer");
    }
}
