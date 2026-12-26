package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class QuestionTest {
    @ParameterizedTest
    @CsvSource({
            "Who is the top scorer?, TOP_SCORER",
            "Who has scored the most runs?, TOP_SCORER",
            "Who took the wickets?, WICKETS",
            "How many wickets have fallen?, WICKETS",
            "What's the current score?, SCORE",
            "What’s the run rate?, RATE",
            "What is the required rate?, REQUIRED",
            "How many boundaries?, BOUNDARIES",
            "Runs in the last over?, PREVIOUS_OVER",
            "How many runs were scored in the previous over?, PREVIOUS_OVER",
            "What is the target?, TARGET",
            "Who won?, RESULT",
            "Who won the last match?, LAST_RESULT"
    })
    void recognizesSupportedQuestionsAndVerifiesTheModelSelection(String input, Question expected) {
        var question = Question.normalize(input);
        assertThat(Question.supported(question)).isTrue();
        AiProvider provider = (rules, text, schema) -> new JsonMapper().createObjectNode().put("intent", expected.name());
        assertThat(Question.classify(provider, question)).isEqualTo(expected);
    }
}
