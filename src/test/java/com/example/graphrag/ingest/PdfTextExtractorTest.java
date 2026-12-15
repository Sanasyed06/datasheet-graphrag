package com.example.graphrag.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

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
        assertThat(pdf.pagesWithFigures()).isZero();
    }

    @Test
    void addsFigureDescriptionsUnderTheirPageAndSkipsPagesWithoutFigures() throws Exception {
        List<Integer> described = new CopyOnWriteArrayList<>();
        var extractor = new PdfTextExtractor((page, png) -> {
            assertThat(png).startsWith(0x89, 'P', 'N', 'G');
            described.add(page);
            return page == 2 ? "Figure: base 4098-9792 wiring, terminals 1 to 6." : "NONE";
        }, 50, 2);

        var pdf = extractor.extract(Path.of("data", "S4098-0019_TrueAlarm_Analog_Sensors.pdf"));

        assertThat(described).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6);
        assertThat(pdf.pagesWithFigures()).isEqualTo(1);
        String page2 = pdf.text().substring(pdf.text().indexOf("[Page 2]"), pdf.text().indexOf("[Page 3]"));
        assertThat(page2).endsWith("[Figures on page 2]\nFigure: base 4098-9792 wiring, terminals 1 to 6.\n\n");
        assertThat(pdf.text()).doesNotContain("NONE", "[Figures on page 1]");
    }
}
