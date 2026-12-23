package com.krikbuzz.live.match;

import com.krikbuzz.live.match.Cricket.Card;
import com.krikbuzz.live.match.Cricket.Innings;
import com.krikbuzz.live.match.Scoreboard.Batter;
import com.krikbuzz.live.match.Scoreboard.Bowler;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.stream.IntStream;

import static com.krikbuzz.live.match.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CricketTest {
    private static Card start(Integer target) {
        var innings = new Innings(UUID.randomUUID(), target == null ? 1 : 2, "A", "B",
                target, 0, 0, 0, 0, 0, 1, 0, false);
        return new Card(innings,
                IntStream.range(0, 11).mapToObj(n -> new Batter(n, "Bat " + n, 0, 0, 0, 0, false)).toList(),
                IntStream.range(0, 5).mapToObj(n -> new Bowler(n, "Bowl " + n, 0, 0, 0)).toList());
    }

    private static Card play(Card card, Outcome... outcomes) {
        for (Outcome outcome : outcomes) card = Cricket.play(card, outcome).after();
        return card;
    }

    private static Card repeat(Card card, Outcome outcome, int count) {
        for (int n = 0; n < count; n++) card = play(card, outcome);
        return card;
    }

    @Test
    void legalScoringAndReconciliation() {
        var card = play(start(null), DOT, FOUR, SIX, TRIPLE, DOUBLE, SINGLE, BYE, LEG_BYE, WIDE, NO_BALL);
        var score = card.snapshot();
        assertThat(score.runs()).isEqualTo(20);
        assertThat(score.extras()).isEqualTo(4);
        assertThat(score.legalBalls()).isEqualTo(8);
        assertThat(score.runRate()).isEqualTo(15.0);
        assertThat(card.batting().getFirst()).isEqualTo(new Batter(0, "Bat 0", 13, 5, 1, 1, false));
        assertThat(card.batting().stream().mapToInt(Batter::runs).sum() + score.extras()).isEqualTo(score.runs());
        assertThat(card.batting().stream().mapToInt(Batter::balls).sum()).isEqualTo(9);
        assertThat(card.bowling().stream().mapToInt(Bowler::runs).sum()).isEqualTo(18);
    }

    @Test
    void freeHitSurvivesIllegalAttemptsAndCannotBeBowled() {
        var card = play(start(null), NO_BALL, WIDE, NO_BALL);
        assertThat(card.innings().freeHit()).isTrue();
        assertThat(card.innings().ball()).isOne();
        assertThat(card.snapshot().runRate()).isZero();
        assertThat(card.snapshot().striker().balls()).isEqualTo(2);
        assertThatThrownBy(() -> play(card, BOWLED)).isInstanceOf(IllegalArgumentException.class);
        assertThat(play(card, DOT).innings().freeHit()).isFalse();
    }

    @Test
    void sixLegalBallsRotateEndsAndBowler() {
        var five = play(start(null), SINGLE, DOUBLE, DOT, WIDE, FOUR, DOT);
        assertThat(five.innings().strikerIndex()).isOne();
        assertThat(five.innings().over()).isOne();
        var six = play(five, SINGLE);
        assertThat(six.innings().strikerIndex()).isOne();
        assertThat(six.innings().bowlerIndex()).isOne();
        assertThat(six.innings().over()).isEqualTo(2);
        assertThat(play(five, DOT).innings().strikerIndex()).isZero();
        assertThat(repeat(six, DOT, 11).snapshot().overs()).isEqualTo("2.5");
    }

    @Test
    void allOutAndReplacementOnLastBallOfOver() {
        var card = play(repeat(start(null), DOT, 5), BOWLED);
        assertThat(card.innings().strikerIndex()).isOne();
        assertThat(card.innings().nonStrikerIndex()).isEqualTo(2);
        assertThat(card.batting().getFirst().dismissed()).isTrue();
        assertThat(card.bowling().getFirst().wickets()).isOne();
        var done = repeat(card, BOWLED, 9);
        assertThat(done.snapshot().striker()).isNull();
        assertThat(done.innings().complete()).isTrue();
        assertThatThrownBy(() -> play(done, DOT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void twentyOversLimitEachBowlerToFour() {
        var card = repeat(start(null), DOT, 120);
        assertThat(card.snapshot().overs()).isEqualTo("20.0");
        assertThat(card.innings().complete()).isTrue();
        assertThat(card.innings().result()).isNull();
        assertThat(card.bowling()).allMatch(b -> b.legalBalls() == 24);
    }

    @Test
    void chaseAndResults() {
        var chase = start(120);
        assertThat(chase.snapshot().requiredRunRate()).isEqualTo(6.0);
        var won = repeat(chase, SIX, 20);
        assertThat(won.snapshot().result()).isEqualTo("A won by 10 wickets");
        assertThat(won.snapshot().requiredRunRate()).isNull();
        assertThat(repeat(start(121), SINGLE, 120).snapshot().result()).isEqualTo("Tie");
        assertThat(repeat(start(2), BOWLED, 10).snapshot().result()).isEqualTo("B won by 1 run");
        assertThat(play(start(2), TRIPLE).snapshot().runs()).isEqualTo(2);
        assertThat(play(start(2), FOUR).snapshot().runs()).isEqualTo(4);
        var wide = play(repeat(start(1), DOT, 6), WIDE).snapshot();
        assertThat(wide.inningsComplete()).isTrue();
        assertThat(wide.bowler().id()).isOne();
        assertThat(wide.legalBalls()).isEqualTo(6);
    }
}
