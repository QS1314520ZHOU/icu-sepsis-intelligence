package org.icu.sepsis.integration;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;

class DeviceSignalsTest {
  Instant now = Instant.parse("2026-07-03T12:00:00Z");

  List<String> codes(String desc) {
    return DeviceSignals.fromNurseNote("p", "stay", "ICU", desc, now, "n1")
        .stream().map(o -> o.parameterCode).collect(java.util.stream.Collectors.toList());
  }

  @Test void nurseNoteRunningLightsStoppedOnlyPresence() {
    assertEquals(List.of("RRT_ACTIVE"), codes("开始行血液净化治疗，模式 CVVH"));
    assertEquals(List.of("RRT_PRESENT"), codes("暂停 CRRT 治疗"));
    assertEquals(List.of("RRT_PRESENT"), codes("回血下机，CRRT 备用状态"));
    assertEquals(List.of("ECMO_VA_ACTIVE"), codes("行 V-AECMO 治疗"));
    assertEquals(List.of("ECMO_VV_ACTIVE"), codes("VV-ECMO 运行中"));
    assertEquals(List.of("ECMO_ACTIVE"), codes("ECMO 治疗中"));
    assertEquals(List.of("ECMO_PRESENT"), codes("ECMO 暂停，待评估"));
    assertEquals(List.of("IABP_ACTIVE"), codes("IABP 辅助中"));
    assertEquals(List.of("IABP_PRESENT"), codes("拟行 IABP 置入"));
    assertTrue(codes("维持透析，今日未行").contains("CHRONIC_DIALYSIS"));
    assertTrue(codes("患者神志清，继续观察").isEmpty());
  }

  @Test void tubePresenceLifecycleAndTypeGate() {
    assertEquals("ECMO_PRESENT", DeviceSignals.tubePresenceCode("ECMO"));
    assertEquals("IABP_PRESENT", DeviceSignals.tubePresenceCode("IABP"));
    assertEquals("RRT_PRESENT", DeviceSignals.tubePresenceCode("透析管"));
    // Central line / peritoneal dialysis tube never imply CRRT.
    assertNull(DeviceSignals.tubePresenceCode("中心静脉导管"));
    assertNull(DeviceSignals.tubePresenceCode("腹膜透析管"));

    var inPlace = new Document("type", "ECMO")
        .append("startTime", Date.from(now.minus(Duration.ofDays(2))))
        .append("valid", false); // valid is unreliable and must be ignored
    assertTrue(DeviceSignals.tubeInPlaceAt(inPlace, now));
    var removed = new Document("type", "透析管")
        .append("startTime", Date.from(now.minus(Duration.ofDays(2))))
        .append("unPlannedEndTube", Date.from(now.minus(Duration.ofHours(3))));
    assertFalse(DeviceSignals.tubeInPlaceAt(removed, now));
    var future = new Document("type", "IABP")
        .append("startTime", Date.from(now.plus(Duration.ofHours(1))));
    assertFalse(DeviceSignals.tubeInPlaceAt(future, now));
    var pulled = new Document("type", "ECMO")
        .append("startTime", Date.from(now.minus(Duration.ofDays(1))))
        .append("tubeRecordList", List.of(new Document("time",
            Date.from(now.minus(Duration.ofHours(2)))).append("desc", "拔除ECMO置管")));
    assertFalse(DeviceSignals.tubeInPlaceAt(pulled, now));
  }
}
