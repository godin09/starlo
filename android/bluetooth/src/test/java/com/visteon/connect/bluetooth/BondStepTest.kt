package com.visteon.connect.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Test

class BondStepTest {
    @Test fun temporaryAbsence() {
        assertEquals(BondStep.WAIT, bondStep(false,false,0))
        assertEquals(BondStep.READY, bondStep(true,true,3))
    }
    @Test fun wrongDevice() = assertEquals(BondStep.STOP, bondStep(false,true,30))
    @Test fun incomplete() = assertEquals(BondStep.STOP, bondStep(true,false,30))
    @Test fun missing() = assertEquals(BondStep.STOP, bondStep(false,false,30))
    @Test fun valid() = assertEquals(BondStep.READY, bondStep(true,true,0))
}
