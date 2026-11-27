package org.kaijinlab.gadgetfs

import org.junit.Assert.*
import org.junit.Test

class StockUsbDiscoveryTest {
    private fun select(inventory: String) = StockUsbDiscovery.select(inventory, null, null, null)

    @Test fun selectsAndroidControllerInsteadOfDummyOrUnrelatedPorts() {
        val target = select("android:mtu3\nudc:dummy_udc.0\nudc:mtu3\nudc:other\n" +
            "gadget:g1:mtu3:linked\ngadget:foreign:other:unknown\n")
        assertEquals(StockUsbTarget("g1", "mtu3", "mtu3"), target)
    }

    @Test fun refusesAControllerOwnedByAnotherApp() {
        assertThrows(IllegalArgumentException::class.java) {
            select("android:msm_hsusb\nudc:msm_hsusb\ngadget:g1::defined\n" +
                "gadget:foreign:msm_hsusb:unknown\n")
        }
    }

    @Test fun refusesAmbiguousUnboundStockGadgets() {
        assertThrows(IllegalArgumentException::class.java) {
            select("udc:dwc3\ngadget:g1::defined\ngadget:g2::defined\n")
        }
    }

    @Test fun supportsUnboundStockWithoutGuessingAnotherControllersOwnership() {
        assertEquals(StockUsbTarget("g1", "dwc3", ""),
            select("android:dwc3\nudc:dwc3\ngadget:g1::linked\n"))
    }

    @Test fun rejectsDuplicateNamesAndPathTraversal() {
        for (inventory in listOf(
            "udc:dwc3\ngadget:g1::linked\ngadget:g1::defined\n",
            "udc:dwc3\ngadget:../other:dwc3:linked\n",
            "udc:dummy_udc.0\ngadget:g1::linked\n")) {
            assertThrows(IllegalArgumentException::class.java) { select(inventory) }
        }
    }
}
