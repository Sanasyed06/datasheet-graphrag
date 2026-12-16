package com.example.graphrag.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import com.example.graphrag.ingest.PdfFigureFinder.Figure;

class PdfFigureFinderTest {

    @Test
    void findsEachPictureWithItsCaption() throws IOException {
        try (PDDocument pdf = Loader.loadPDF(new java.io.File("data/S4098-0019_TrueAlarm_Analog_Sensors.pdf"))) {
            assertThat(PdfFigureFinder.find(pdf, 0)).extracting(Figure::caption)
                    .containsExactly("Figure 1: 4098-9714 TrueAlarm photoelectric sensor mounted in base");
            assertThat(PdfFigureFinder.find(pdf, 1)).extracting(Figure::caption).containsExactly(
                    "Figure 2: Remote red LED alarm indicator", "Figure 3: Mounting reference");
            assertThat(PdfFigureFinder.find(pdf, 2)).extracting(Figure::caption).containsExactly(
                    "Figure 4: 4098-9714 photoelectric sensor with base",
                    "Figure 5: 4098-9733 heat sensor with base",
                    "Figure 6: 4098-9734 high temperature heat sensor with base");
            // Page 4 only has tables, drawn as vector graphics.
            assertThat(PdfFigureFinder.find(pdf, 3)).isEmpty();

            Figure heatSensor = PdfFigureFinder.find(pdf, 2).get(1);
            assertThat(heatSensor.width()).isBetween(243.0, 270.0);
            assertThat(heatSensor.height()).isBetween(106.0, 140.0);
        }
    }
}
