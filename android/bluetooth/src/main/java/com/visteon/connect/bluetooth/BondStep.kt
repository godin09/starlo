package com.visteon.connect.bluetooth

internal enum class BondStep { READY, WAIT, STOP }
internal fun bondStep(exactAddress: Boolean, bonded: Boolean, pass: Int): BondStep = when {
    exactAddress && bonded -> BondStep.READY
    pass >= 30 -> BondStep.STOP
    else -> BondStep.WAIT
}
