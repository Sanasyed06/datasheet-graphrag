package com.example.graphrag.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.SourceDocument;
import com.example.graphrag.model.GraphIndex.TextUnit;
import com.example.graphrag.query.AnswerImages.PageImage;

class AnswerImagesTest {

    private static final String WITH_FIGURES = """
            [Page 1]
            Intro text

            [Page 2]
            Base text
            [Figures on page 2]
            Figure: 4098-9792 base, terminal wiring for a remote LED.

            [Page 3]
            Sensor text
            [Figures on page 3]
            Figure: photo of the sensor head.
            """;

    private static GraphIndex index(String documentText) {
        return new GraphIndex(Instant.EPOCH,
                List.of(new SourceDocument("0", "sheet.pdf", "Sheet", 3, documentText)),
                List.of(new TextUnit("0", "0", "a", List.of(1, 2), null),
                        new TextUnit("1", "0", "b", List.of(3), null)),
                List.of(new Entity("5", "SENSOR", "PRODUCT", "", List.of("1"), 0, null)),
                List.of(), List.of(), List.of());
    }

    @Test
    void returnsOnlyThePageWhoseFigureShowsTheAskedPart() {
        List<PageImage> images = AnswerImages.select(index(WITH_FIGURES), "How is the 4098-9792 base wired?",
                "It uses terminals 1-6 [Data: Sources (0); Entities (5)].", 3);

        // Page 1 is cited but has no figures; page 3 has figures but not of the 4098-9792.
        assertThat(images).containsExactly(new PageImage("0", "sheet.pdf", 2, 0, "", "/api/pages/0/2.png"));
    }

    @Test
    void narrowsAPageToTheFigureOfTheAskedPart() {
        AnswerImages.FigureLookup lookup = (doc, page) -> page == 2
                ? List.of(new AnswerImages.FigureInfo(1, "Figure 2: 4098-9792 base wiring"),
                        new AnswerImages.FigureInfo(2, "Figure 3: Mounting reference"))
                : List.of();

        List<PageImage> images = AnswerImages.select(index(WITH_FIGURES), "How is the 4098-9792 base wired?",
                "It uses terminals 1-6 [Data: Sources (0); Entities (5)].", 3, lookup);

        assertThat(images).containsExactly(new PageImage("0", "sheet.pdf", 2, 1, "Figure 2: 4098-9792 base wiring",
                "/api/figures/0/2/1.png"));
    }

    @Test
    void picksTheFigureWhoseCaptionMatchesTheQuestionWords() {
        List<AnswerImages.FigureInfo> figures = List.of(
                new AnswerImages.FigureInfo(1, "Figure 2: Remote red LED alarm indicator"),
                new AnswerImages.FigureInfo(2, "Figure 3: Mounting reference"));

        assertThat(AnswerImages.matchingFigures(figures, List.of(), List.of("mounting", "reference")))
                .extracting(AnswerImages.FigureInfo::number).containsExactly(2);
        assertThat(AnswerImages.matchingFigures(figures, List.of(), List.of("colour")))
                .extracting(AnswerImages.FigureInfo::number).containsExactly(1, 2);
    }

    @Test
    void returnsTheBestMatchingFigurePageForVisualQuestionsWithoutPartNumbers() {
        List<PageImage> images = AnswerImages.select(index(WITH_FIGURES), "What does the sensor head look like?",
                "[Data: Sources (0); Entities (5)]", 3);

        assertThat(images).extracting(PageImage::page).containsExactly(3);
    }

    @Test
    void returnsNothingForQuestionsThatDoNotNeedAPicture() {
        assertThat(AnswerImages.select(index(WITH_FIGURES), "Which relay does the 4098-9792 base use?",
                "[Data: Sources (0); Entities (5)]", 3)).isEmpty();
    }

    @Test
    void returnsCitedPagesWhenTheIndexHasNoFigureDescriptions() {
        List<PageImage> images = AnswerImages.select(index("[Page 1]\nx\n[Page 2]\ny\n"), "Show the wiring diagram",
                "Answer [Data: Sources (0)]", 1);

        assertThat(images).extracting(PageImage::page).containsExactly(1);
    }

    @Test
    void returnsNothingWithoutCitationsOrWhenDisabled() {
        assertThat(AnswerImages.select(index("[Page 1]\nx\n"), "Show the diagram", "No citations here.", 3)).isEmpty();
        assertThat(AnswerImages.select(index(WITH_FIGURES), "Show the diagram", "[Data: Sources (0)]", 0)).isEmpty();
    }
}
