package com.androtv.remote

internal data class IrPreset(val id: String, val brand: String, val model: String, val signals: Map<Int, IrSignal>)

// Remote command/address data from the CC0 Flipper-IRDB captures:
// https://github.com/Lucaslhm/Flipper-IRDB/tree/main/TVs
internal val irPresets = listOf(
    IrPreset("samsung-bn59", "Samsung", "BN59-01175N / Samsung32", samsung38(0x07, mapOf(
        3 to 0x79, 4 to 0x58, 19 to 0x60, 20 to 0x61, 21 to 0x65, 22 to 0x62,
        23 to 0x68, 24 to 0x07, 25 to 0x0B, 26 to 0x02, 126 to 0x47, 127 to 0x4A, 164 to 0x0F
    ))),
    IrPreset("lg-4k", "LG", "LG 4K TV / NEC", nec38(0x04, mapOf(
        3 to 0x7C, 4 to 0x28, 19 to 0x40, 20 to 0x41, 21 to 0x07, 22 to 0x06,
        23 to 0x44, 24 to 0x02, 25 to 0x03, 26 to 0x08, 126 to 0xB0, 127 to 0xBA, 164 to 0x09
    ))),
    IrPreset("sony-bravia", "Sony", "BRAVIA / SIRC", sony40(1, 12, mapOf(
        19 to 0x74, 20 to 0x75, 21 to 0x34, 22 to 0x33, 23 to 0x65,
        24 to 0x12, 25 to 0x13, 26 to 0x15, 164 to 0x14
    )) + sony40(0x97, 15, mapOf(4 to 0x23))),
    IrPreset("hisense-55u6k", "Hisense", "55U6K / NEC", nec38(0x04, mapOf(
        3 to 0x4A, 4 to 0x04, 19 to 0x56, 20 to 0x57, 21 to 0x58, 22 to 0x59,
        23 to 0x5A, 24 to 0x02, 25 to 0x03, 26 to 0x08, 126 to 0x6B, 127 to 0x6B, 164 to 0x09
    )))
)

private fun nec38(address: Int, commands: Map<Int, Int>) = commands.mapValues { (_, command) ->
    pulseDistance38(9000, intArrayOf(address, address xor 0xFF, command, command xor 0xFF))
}

private fun samsung38(address: Int, commands: Map<Int, Int>) = commands.mapValues { (_, command) ->
    pulseDistance38(4500, intArrayOf(address, address, command, command xor 0xFF))
}

private fun pulseDistance38(header: Int, bytes: IntArray): IrSignal {
    val pattern = buildList {
        add(header)
        add(4500)
        for (byte in bytes) {
            repeat(8) { bit ->
                add(560)
                add(if (byte and (1 shl bit) != 0) 1690 else 560)
            }
        }
        add(560)
        add(20000)
    }
    return IrSignal(38000, pattern.toIntArray())
}

private fun sony40(address: Int, bitCount: Int, commands: Map<Int, Int>) = commands.mapValues { (_, command) ->
    val payload = (address shl 7) or command
    val frame = buildList {
        add(2400)
        add(600)
        repeat(bitCount) { bit ->
            add(if (payload and (1 shl bit) != 0) 1200 else 600)
            add(600)
        }
    }.toIntArray()
    frame[frame.lastIndex] += 45000 - frame.sum()
    IrSignal(40000, frame + frame + frame)
}
