package eve.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class DeviceTest {
    private fun p(json: String) = ToolParser.parse("device_control", json)

    @Test fun parsesFlashlight() =
        assertEquals(Action.DeviceControl(DeviceOp.FLASHLIGHT_ON, null, VolumeStream.MEDIA),
            p("""{"action":"flashlight_on"}""").getOrThrow())

    @Test fun parsesRingVolumeSet() =
        assertEquals(Action.DeviceControl(DeviceOp.VOLUME_SET, 40, VolumeStream.RING),
            p("""{"action":"volume_set","value":40,"stream":"ring"}""").getOrThrow())

    @Test fun volumeSetNeedsValue() = assertTrue(p("""{"action":"volume_set"}""").isFailure)
    @Test fun rejectsOutOfRangePercent() = assertTrue(p("""{"action":"volume_set","value":101}""").isFailure)
    @Test fun rejectsUnknownAction() = assertTrue(p("""{"action":"wifi_on"}""").isFailure)

    @Test fun percentToIndex() {
        assertEquals(6, Volume.toIndex(40, 15))
        assertEquals(0, Volume.toIndex(0, 15))
        assertEquals(15, Volume.toIndex(100, 15))
    }

    @Test fun indexToPercent() = assertEquals(40, Volume.toPercent(6, 15))

    @Test fun stepIsAtLeastOne() {
        assertEquals(1, Volume.step(7))
        assertEquals(3, Volume.step(30))
    }

    @Test fun catalogHasDeviceControl() = assertTrue(ToolCatalog.specs.any { it.function.name == "device_control" })
}
