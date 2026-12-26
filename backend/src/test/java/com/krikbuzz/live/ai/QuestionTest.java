package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuestionTest {
    private final JsonMapper json = new JsonMapper();

    @ParameterizedTest
    @ValueSource(strings = {
            "Who is the top scorer?", "Whose bat's doing the damage so far?",
            "who's piled up the most runs here mate", "batter with the biggest tally pls",
            "Who has scored the most runs?", "top run getter rn?", "Leading run-scorer, please?",
            "Sabse zyada run kisne banaye?", "Who's topping the run charts right now?"
    })
    void passesUnfamiliarWordingToProviderUnchanged(String input) throws Exception {
        var response = json.readTree("""
                {"status":"QUERY","queries":[{"metric":"RUNS","operation":"LEADERS"}]}
                """);
        AiProvider provider = (rules, text, schema) -> {
            assertThat(text).isEqualTo(input);
            assertThat(rules).doesNotContain(input);
            assertThat(json.valueToTree(schema).at("/properties/queries/items/properties/metric/enum").isArray()).isTrue();
            return response;
        };
        assertThat(Question.unsafe(input)).isFalse();
        var q = Question.interpret(provider, input).queries().getFirst();
        assertThat(q.metric()).isEqualTo(CricketQuery.Metric.RUNS);
        assertThat(q.operation()).isEqualTo(CricketQuery.Operation.LEADERS);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "null", "{}", "[]", "{'metric':'AVERAGE_SPEED'}", "{'metric':'SCORE','answer':'999'}",
            "{'metric':'SCORE','sql':'SELECT 1'}", "{'metric':'SIXES','player':'Aarav Sen'}",
            "{'metric':'WICKETS','team':'Australia'}", "{'metric':'RUNS','scope':'NUMBERED','cycle':0}",
            "{'metric':'RUNS','scope':'NUMBERED','cycle':9223372036854775808}", "{'metric':'RUNS','cycle':2}",
            "{'metric':'RUNS','window':'RANGE','fromOver':5,'toOver':4}",
            "{'metric':'RUNS','window':'RANGE','fromOver':1,'toOver':21}",
            "{'metric':'RUNS','window':'RANGE','fromOver':1,'toOver':'3'}",
            "{'metric':'RUNS','window':'RANGE','fromOver':1.5,'toOver':3}",
            "{'metric':'RUNS','window':'RANGE','fromOver':1}", "{'metric':'RUNS','innings':3}",
            "{'metric':'RUNS','count':1}", "{'metric':'WICKETS','window':'LAST_N_OVERS','count':0}",
            "{'metric':'SCORE','operation':'LEADERS'}", "{'metric':'ECONOMY','role':'BATTER'}",
            "{'metric':'TARGET','window':'POWERPLAY'}", "{'metric':'STRIKE_RATE','actor':'CURRENT_BOWLER'}",
            "{'metric':'NEEDED','operation':'COMPARE'}", "{'metric':'RUN_RATE','operation':'LAST'}",
            "{'metric':'RESULT','scope':'PREVIOUS','actor':'STRIKER'}", "{'metric':null}",
            "{'metric':'RUNS','window':'ALL','fromOver':1,'toOver':2}"
    })
    void rejectsInvalidOrInventedParameters(String item) throws Exception {
        var plan = json.readTree("{\"status\":\"QUERY\",\"queries\":[" + item.replace('\'', '"') + "]}");
        assertThatThrownBy(() -> Question.interpret((rules, text, schema) -> plan, "Any runs here?"))
                .isInstanceOf(AiProvider.Unavailable.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{'status':'QUERY','queries':[]}", "{'status':'QUERY','queries':[{'metric':'RUNS'},"
            + "{'metric':'RUNS'},{'metric':'RUNS'},{'metric':'RUNS'}]}",
            "{'status':'CLARIFY','message':'Invented answer'}", "{'status':'UNSUPPORTED','queries':[]}",
            "{'status':'QUERY','queries':[{'metric':'RUNS'}],'score':99}"})
    void rejectsMalformedPlans(String body) throws Exception {
        var response = json.readTree(body.replace('\'', '"'));
        assertThatThrownBy(() -> Question.interpret((rules, text, schema) -> response, "How is it going?"))
                .isInstanceOf(AiProvider.Unavailable.class);
    }

    @Test
    void resolvesNamesOnlyFromTheRosterAndDoesNotGuessTies() {
        var roster = List.of("Aarav Sen", "Kiran Dev", "Dev Batra", "Finn Walker");
        assertThat(Names.resolve("Aarva Sen", roster)).containsExactly("Aarav Sen");
        assertThat(Names.resolve("finn walkr", roster)).containsExactly("Finn Walker");
        assertThat(Names.resolve("dév", roster)).containsExactly("Kiran Dev", "Dev Batra");
        assertThat(Names.resolve("Kohli", roster)).isEmpty();
        assertThat(Names.resolve("AUS", List.of("Australia", "India"))).containsExactly("Australia");
    }
}
