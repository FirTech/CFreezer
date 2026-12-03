package nep.timeline.cfreezer.shared.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class DecisionTimelineTest {
    private static DecisionTimeline.Row row(long seconds, String pkg, String action, String reason, long cost) {
        return new DecisionTimeline.Row(seconds, pkg, 0, action, reason, cost);
    }

    @Test
    public void roundTripsRows() {
        List<DecisionTimeline.Row> rows = List.of(
                row(1700000000L, "com.tencent.mm", DecisionReasonLabels.ACTION_FREEZE,
                        DecisionReasonLabels.REASON_OK, 42L),
                row(1700000005L, "com.tencent.mm", DecisionReasonLabels.ACTION_EXEMPT,
                        DecisionReasonLabels.REASON_INPUT, 0L)
        );

        List<DecisionTimeline.Row> decoded = DecisionTimeline.decode(DecisionTimeline.encode(rows));

        assertEquals(2, decoded.size());
        assertEquals("com.tencent.mm", decoded.get(0).packageName);
        assertEquals(DecisionReasonLabels.ACTION_FREEZE, decoded.get(0).action);
        assertEquals(42L, decoded.get(0).costMs);
        assertEquals(DecisionReasonLabels.REASON_INPUT, decoded.get(1).reason);
    }

    @Test
    public void dropsRowsWhoseVocabularyIsUnknown() {
        List<DecisionTimeline.Row> rows = List.of(
                row(1700000000L, "com.a", "exploded", DecisionReasonLabels.REASON_OK, 1L),
                row(1700000001L, "com.b", DecisionReasonLabels.ACTION_FREEZE, "because_reasons", 1L),
                row(1700000002L, "com.c", DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.REASON_OK, 1L)
        );

        List<DecisionTimeline.Row> decoded = DecisionTimeline.decode(DecisionTimeline.encode(rows));

        assertEquals(1, decoded.size());
        assertEquals("com.c", decoded.get(0).packageName);
    }

    @Test
    public void encodeSkipsInvalidRowsRatherThanEmittingBlankLines() {
        List<DecisionTimeline.Row> rows = List.of(
                row(0L, "com.zeroTime", DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.REASON_OK, 1L),
                row(1700000000L, "", DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.REASON_OK, 1L),
                row(1700000001L, "com.valid", DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.REASON_OK, 1L)
        );

        String encoded = DecisionTimeline.encode(rows);

        assertEquals(1, encoded.split("\n").length);
        assertEquals(1, DecisionTimeline.decode(encoded).size());
    }

    @Test
    public void appendKeepsTheNewestRowsOnly() {
        List<DecisionTimeline.Row> rows = Collections.emptyList();
        for (int index = 0; index < 5; index++) {
            rows = DecisionTimeline.append(rows, row(1700000000L + index, "com.app" + index,
                    DecisionReasonLabels.ACTION_FREEZE, DecisionReasonLabels.REASON_OK, index), 3);
        }

        assertEquals(3, rows.size());
        assertEquals("com.app2", rows.get(0).packageName);
        assertEquals("com.app4", rows.get(2).packageName);
    }

    @Test
    public void appendIgnoresNullRow() {
        List<DecisionTimeline.Row> rows = DecisionTimeline.append(Collections.emptyList(), null, 4);

        assertTrue(rows.isEmpty());
    }

    @Test
    public void separatorsInsideFieldsCannotForgeExtraRows() {
        DecisionTimeline.Row hostile = new DecisionTimeline.Row(
                1700000000L,
                "com.a\n1700000001|com.b|0|freeze|ok|9",
                0,
                DecisionReasonLabels.ACTION_FREEZE,
                DecisionReasonLabels.REASON_OK,
                1L
        );

        String encoded = DecisionTimeline.encode(List.of(hostile));

        assertEquals(1, encoded.split("\n").length);
        assertEquals(1, DecisionTimeline.decode(encoded).size());
    }

    @Test
    public void decodeRejectsMalformedAndNegativeValues() {
        assertTrue(DecisionTimeline.decode(null).isEmpty());
        assertTrue(DecisionTimeline.decode("").isEmpty());
        assertTrue(DecisionTimeline.decode("garbage").isEmpty());
        assertTrue(DecisionTimeline.decode("1|pkg|0|freeze|ok").isEmpty());
        assertTrue(DecisionTimeline.decode("x|pkg|0|freeze|ok|1").isEmpty());
    }

    @Test
    public void negativeCostIsRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException.class,
                () -> row(1700000000L, "com.a", DecisionReasonLabels.ACTION_FREEZE,
                        DecisionReasonLabels.REASON_OK, -50L));
    }

    @Test
    public void unknownVocabularyIsNotLabeled() {
        assertEquals("", DecisionReasonLabels.actionLabel("nope"));
        assertEquals("", DecisionReasonLabels.reasonLabel("nope"));
        assertEquals("冻结", DecisionReasonLabels.actionLabel(DecisionReasonLabels.ACTION_FREEZE));
        assertEquals("输入法", DecisionReasonLabels.reasonLabel(DecisionReasonLabels.REASON_INPUT));
    }

    @Test
    public void everyDynamicReasonCodeInTheFreezerHasALabel() {
        // monitorReasonCode() emits these codes and CFreezerService feeds them straight into the
        // timeline. A code that reaches the timeline without a label is dropped there, which would
        // make an exemption silently invisible on the card.
        List<String> emitted = List.of(
                "INPUT", "VISIBLE", "LOCATION", "AUDIO", "CAMERA", "RECORDING", "VPN", "NETWORK",
                "WINDOW", "FORE_GROUND", "BROADCASTING"
        );

        for (String code : emitted) {
            String mapped = DecisionReasonLabels.fromMonitorReasonCode(code);
            assertTrue(
                    "dynamic reason code has no label mapping: " + code,
                    DecisionReasonLabels.hasReason(mapped)
            );
        }
    }

    @Test
    public void unknownMonitorReasonCodeMapsToNothingRatherThanBareToken() {
        assertEquals("", DecisionReasonLabels.fromMonitorReasonCode(null));
        assertEquals("", DecisionReasonLabels.fromMonitorReasonCode("SOMETHING_NEW"));
    }
}
