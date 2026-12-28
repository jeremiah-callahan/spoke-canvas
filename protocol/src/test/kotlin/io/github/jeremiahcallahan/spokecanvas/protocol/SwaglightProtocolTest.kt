package io.github.jeremiahcallahan.spokecanvas.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwaglightProtocolTest {

    // --- Golden Byte Vectors (docs/protocol.md §5) ---

    @Test
    fun `golden vector - InitDevice`() {
        val frame = SwaglightCommands.initDevice(mainVersion = 1, minVersion = 1, maxPduFlag = 10)
        assertEquals("686807000101010101010A1016", frame.toHex())
    }

    @Test
    fun `golden vector - GetDeviceInfo`() {
        assertEquals("68680400010202020716", SwaglightCommands.getDeviceInfo().toHex())
    }

    @Test
    fun `golden vectors - OpenRes plaintext and AES-128-ECB`() {
        val plain = SwaglightCommands.openRes(
            frameIndex = 0,
            formatType = 0x1F,
            frameByteSize = 14_400,
            encrypt = false,
        )
        assertEquals("68680A0001030403001F40380000A216", plain.toHex())

        val encrypted = SwaglightCommands.openRes(
            frameIndex = 0,
            formatType = 0x1F,
            frameByteSize = 14_400,
            encrypt = true,
        )
        assertEquals("6868140001030403566B04A5746CEEF316A78E07948DC170DA16", encrypted.toHex())
    }

    @Test
    fun `golden vectors - CloseRes plaintext and AES-128-ECB`() {
        assertEquals(
            "6868050001010503000A16",
            SwaglightCommands.closeRes(frameIndex = 0, encrypt = false).toHex(),
        )
        assertEquals(
            "6868140001010503BE9CF35B542CE221B31F8419F1F7BE2B7516",
            SwaglightCommands.closeRes(frameIndex = 0, encrypt = true).toHex(),
        )
    }

    @Test
    fun `golden vectors - Lock, UnLock, Dormant, Wakeup`() {
        assertEquals("68680400010106040C16", SwaglightCommands.lock().toHex())
        assertEquals("68680400010107040D16", SwaglightCommands.unlock().toHex())
        assertEquals("6868040001010B071416", SwaglightCommands.sleep().toHex())
        assertEquals("6868040001010C071516", SwaglightCommands.wake().toHex())
    }

    @Test
    fun `golden vectors - ConfigSleepMode plaintext and AES-128-ECB`() {
        assertEquals(
            "686807000101110C012C014D16",
            SwaglightCommands.configSleepMode(enable = true, sleepSeconds = 300, encrypt = false).toHex(),
        )
        assertEquals(
            "686814000101110C99106E7471884A4F29BF976CF3E2588BDF16",
            SwaglightCommands.configSleepMode(enable = true, sleepSeconds = 300, encrypt = true).toHex(),
        )
    }

    @Test
    fun `golden vector - ChangeDevName plaintext`() {
        assertEquals(
            "68681D0001010D08537761676C69676874313233000000000000000000000000005716",
            SwaglightCommands.changeDeviceName("Swaglight123", encrypt = false).toHex(),
        )
    }

    @Test
    fun `golden vectors - TransRes standard and legacy off-by-4 checksum quirk`() {
        val data = hexToBytes("DEADBEEF")
        val standard = SwaglightCommands.transRes(
            offset = 0,
            chunk = data,
            checksumMode = TransResChecksumMode.STANDARD,
        )
        assertEquals("68680E0001010303000000000400DEADBEEF4416", standard.toHex())

        val legacyBug = SwaglightCommands.transRes(
            offset = 0,
            chunk = data,
            checksumMode = TransResChecksumMode.LEGACY_OMIT_LAST_4,
        )
        assertEquals("68680E0001010303000000000400DEADBEEF0C16", legacyBug.toHex())
    }

    @Test
    fun `encryption policy is plaintext for v1_1 and v3_1 and encrypted otherwise`() {
        assertFalse(EncryptionPolicy.requiresEncryption(mainVersion = 1, minVersion = 1))
        assertFalse(EncryptionPolicy.requiresEncryption(mainVersion = 3, minVersion = 1))
        assertTrue(EncryptionPolicy.requiresEncryption(mainVersion = 1, minVersion = 2))
        assertTrue(EncryptionPolicy.requiresEncryption(mainVersion = 2, minVersion = 1))
    }

    @Test
    fun `AES zero padding appends full 16-byte block when input is exact multiple of 16`() {
        val encrypted = AesPayloadCipher.encrypt(ByteArray(16))
        assertEquals(32, encrypted.size)
    }

    @Test
    fun `RequestSendRes, PlayRes, and DelRes build properly sized frames`() {
        val resId = ResourceId("A".repeat(64))

        val req = SwaglightCommands.requestSendRes(
            type = ResourceType.STILL,
            frameCount = 1,
            playGapMs = 1000,
            resourceId = resId,
            encrypt = false,
        )
        val decodedReq = (FrameCodec.decode(req) as ProtocolResult.Success).value
        assertEquals(0x08, decodedReq.opcode)
        // 4B hdr + 1B type + 1B frames + 2B gap + 32B resId = 40 bytes
        assertEquals(40, decodedReq.payload.size)

        val play = SwaglightCommands.playRes(
            resourceIds = listOf(resId),
            intervalMs = 3000,
            encrypt = false,
        )
        val decodedPlay = (FrameCodec.decode(play) as ProtocolResult.Success).value
        assertEquals(0x09, decodedPlay.opcode)
        // 4B hdr + 1B playType + 1B count + 2B interval + 18*32B slots = 584 bytes
        assertEquals(584, decodedPlay.payload.size)
        // Second slot should be padded with 0xFF
        assertEquals(0xFF.toByte(), decodedPlay.payload[4 + 4 + 32])

        val delAll = SwaglightCommands.deleteAllRes(encrypt = false)
        val decodedDel = (FrameCodec.decode(delAll) as ProtocolResult.Success).value
        assertEquals(0x0A, decodedDel.opcode)
        // 4B hdr + 1B delType(1) + 1B count(0) + 18*32B slots = 582 bytes
        assertEquals(582, decodedDel.payload.size)
        assertEquals(1.toByte(), decodedDel.payload[4])
    }

    @Test
    fun `parseInitResponse extracts firmware version and maxPdu`() {
        val frame = FrameCodec.encode(hexToBytes("010101010001020A"))
        val decoded = (FrameCodec.decode(frame) as ProtocolResult.Success).value
        val init = (SwaglightParsers.parseInitResponse(decoded) as ProtocolResult.Success).value
        assertEquals(FirmwareStatus.OK, init.status)
        assertEquals(1, init.mainVersion)
        assertEquals(2, init.minVersion)
        assertEquals(10, init.maxPdu)
        assertTrue(init.requiresEncryption)
    }

    @Test
    fun `parseDeviceInfo decodes geometry, 2S battery voltage, status flags, and active stored IDs`() {
        val id1 = "0123456789ABCDEF".repeat(4) // 64 hex chars = 32 bytes
        val args = ByteArray(10 + 18 * 32) { 0xFF.toByte() }
        args[0] = 0x00 // errCode OK
        args[1] = 19 // firstLedOffsetCenter
        args[2] = 47 // ledNumPerLightBar (Quad)
        args[3] = 25 // regCovNum
        args[4] = 20 // maxFrameCount
        // batteryMv = 7600 mV (0x1DB0 LE -> B0 1D)
        args[5] = 0xB0.toByte()
        args[6] = 0x1D.toByte()
        args[7] = 0x00 // awake
        args[8] = 0x01 // locked
        args[9] = 15 // devContainerCapacity
        hexToBytes(id1).copyInto(args, destinationOffset = 10)

        val frame = FrameCodec.encode(hexToBytes("01020202") + args)
        val decoded = (FrameCodec.decode(frame) as ProtocolResult.Success).value
        val info = (SwaglightParsers.parseDeviceInfo(decoded) as ProtocolResult.Success).value

        assertEquals(19, info.firstLedOffsetCenter)
        assertEquals(47, info.ledNumPerLightBar)
        assertEquals(25, info.regCovNum)
        assertEquals(20, info.maxFrameCount)
        assertEquals(7600, info.batteryMv)
        assertEquals(7.6f, info.batteryVolts, 0.001f)
        assertFalse(info.isSleeping)
        assertTrue(info.isLocked)
        assertEquals(15, info.remainingCapacity)
        assertEquals(listOf(ResourceId(id1)), info.storedResourceIds)
    }

    @Test
    fun `parseSimpleStatus maps firmware error codes cleanly`() {
        val existsFrame = (FrameCodec.decode(FrameCodec.encode(hexToBytes("0101080305"))) as ProtocolResult.Success).value
        val fullFrame = (FrameCodec.decode(FrameCodec.encode(hexToBytes("0101080306"))) as ProtocolResult.Success).value

        assertEquals(
            FirmwareStatus.PHOTO_ID_EXISTS,
            (SwaglightParsers.parseStatus(existsFrame) as ProtocolResult.Success).value,
        )
        assertEquals(
            FirmwareStatus.FLASH_FULL,
            (SwaglightParsers.parseStatus(fullFrame) as ProtocolResult.Success).value,
        )
    }

    @Test
    fun `parseUnsolicitedEvent detects anti-theft alarm, hall speed, binary speed fallback, and hall fault`() {
        val alarm = (FrameCodec.decode(FrameCodec.encode(hexToBytes("01010F0001"))) as ProtocolResult.Success).value
        assertEquals(UnsolicitedEvent.AntiTheftAlarm, SwaglightParsers.parseUnsolicitedEvent(alarm))

        val speedBytes = "24.5".encodeToByteArray()
        val speed = (FrameCodec.decode(FrameCodec.encode(hexToBytes("01011000") + speedBytes)) as ProtocolResult.Success).value
        assertEquals(UnsolicitedEvent.SpeedTelemetry("24.5"), SwaglightParsers.parseUnsolicitedEvent(speed))

        // Non-printable binary payload falls back to hex string instead of garbled UTF-8
        val binarySpeed = (FrameCodec.decode(FrameCodec.encode(hexToBytes("0101100001FE"))) as ProtocolResult.Success).value
        assertEquals(UnsolicitedEvent.SpeedTelemetry("0x01FE"), SwaglightParsers.parseUnsolicitedEvent(binarySpeed))

        val fault = (FrameCodec.decode(FrameCodec.encode(hexToBytes("0101120001"))) as ProtocolResult.Success).value
        assertEquals(UnsolicitedEvent.HallSensorFault, SwaglightParsers.parseUnsolicitedEvent(fault))

        assertEquals(200, SwaglightCommands.MIN_GIF_PLAY_GAP_MS)
    }

    @Test
    fun `threeColorCode decodes trailing 3 digits of Swaglight or Balight device name`() {
        assertEquals(
            listOf(PairingRingColor.RED, PairingRingColor.GREEN, PairingRingColor.BLUE),
            PairingRingColor.fromDeviceName("Swaglight123"),
        )
        assertEquals(
            listOf(PairingRingColor.BLACK, PairingRingColor.BLUE, PairingRingColor.RED),
            PairingRingColor.fromDeviceName("Balight031"),
        )
        assertEquals(null, PairingRingColor.fromDeviceName("RandomDevice"))
        assertEquals(null, PairingRingColor.fromDeviceName(null))
        assertEquals(null, PairingRingColor.fromDeviceName("Balight12"))
        assertEquals(null, PairingRingColor.fromDeviceName("Swaglight19Z"))
    }

    @Test
    fun `AesPayloadCipher encrypt and decrypt round-trip across block boundaries and reject invalid ciphertext`() {
        for (len in listOf(1, 7, 15, 16, 17, 32)) {
            val plain = ByteArray(len) { (it * 13 + 5).toByte() }
            val cipher = AesPayloadCipher.encrypt(plain)
            val expectedLen = len + (16 - (len % 16))
            assertEquals("Encrypted length for $len bytes", expectedLen, cipher.size)
            val decrypted = AesPayloadCipher.decrypt(cipher)
            assertEquals(expectedLen, decrypted.size)
            assertTrue(plain.contentEquals(decrypted.copyOfRange(0, len)))
            assertTrue(decrypted.copyOfRange(len, expectedLen).all { it == 0.toByte() })
        }

        val badInputs = listOf(ByteArray(0), ByteArray(15), ByteArray(17))
        for (bad in badInputs) {
            val threw = try {
                AesPayloadCipher.decrypt(bad)
                false
            } catch (_: IllegalArgumentException) {
                true
            }
            assertTrue("Expected IllegalArgumentException for len=${bad.size}", threw)
        }
    }

    @Test
    fun `ProtocolModels modelLabel, battery clamping, status codes, and validation edge cases`() {
        assertEquals("Swaglight Quad", InitResponse(FirmwareStatus.OK, 1, 2, 10).modelLabel)
        assertEquals("Swaglight Duo", InitResponse(FirmwareStatus.OK, 2, 1, 10).modelLabel)
        assertEquals("Swaglight Ranger", InitResponse(FirmwareStatus.OK, 3, 1, 10).modelLabel)
        assertEquals("Unknown (v9.4)", InitResponse(FirmwareStatus.OK, 9, 4, 10).modelLabel)
        assertFalse(EncryptionPolicy.requiresEncryption(1, 1))
        assertFalse(EncryptionPolicy.requiresEncryption(3, 1))
        assertTrue(EncryptionPolicy.requiresEncryption(2, 1))

        val lowBat = DeviceInfo(19, 47, 25, 6, batteryMv = 6000, isSleeping = false, isLocked = false, remainingCapacity = 10, storedResourceIds = emptyList())
        val highBat = lowBat.copy(batteryMv = 9000)
        assertEquals(0, lowBat.batteryPercent)
        assertEquals(100, highBat.batteryPercent)

        assertEquals(FirmwareStatus.DEVICE_IN_SLEEP, FirmwareStatus.fromCode(0x0B))
        assertEquals(FirmwareStatus.UNKNOWN, FirmwareStatus.fromCode(0xFE))

        assertTrue(try { ResourceId("short"); false } catch (_: IllegalArgumentException) { true })
        assertTrue(try { ResourceId("z".repeat(64)); false } catch (_: IllegalArgumentException) { true })
        assertTrue(try { ResourceId.fromBytes(ByteArray(16)); false } catch (_: IllegalArgumentException) { true })
        assertTrue(try { hexToBytes("ABC"); false } catch (_: IllegalArgumentException) { true })
    }

    @Test
    fun `parsers handle malformed payloads, wrong opcodes, empty slots, and lock-unlock-delete frames`() {
        val lockFrame = (FrameCodec.decode(SwaglightCommands.lock()) as ProtocolResult.Success).value
        assertEquals(SwaglightCommands.OPCODE_LOCK, lockFrame.opcode)
        val unlockFrame = (FrameCodec.decode(SwaglightCommands.unlock()) as ProtocolResult.Success).value
        assertEquals(SwaglightCommands.OPCODE_UNLOCK, unlockFrame.opcode)

        val id = ResourceId("AB".repeat(32))
        val delOne = (FrameCodec.decode(SwaglightCommands.deleteRes(listOf(id), encrypt = false)) as ProtocolResult.Success).value
        assertEquals(SwaglightCommands.OPCODE_DEL_RES, delOne.opcode)
        assertEquals(0.toByte(), delOne.payload[4])
        assertEquals(1.toByte(), delOne.payload[5])

        // Wrong opcodes & short payloads
        assertTrue(SwaglightParsers.parseInitResponse(lockFrame) is ProtocolResult.Failure)
        val shortInit = ProtocolFrame(byteArrayOf(0x01, 0x01, 0x01, 0x01, 0x00))
        assertTrue(SwaglightParsers.parseInitResponse(shortInit) is ProtocolResult.Failure)

        assertTrue(SwaglightParsers.parseDeviceInfo(lockFrame) is ProtocolResult.Failure)
        val shortInfo = ProtocolFrame(byteArrayOf(0x01, 0x02, 0x02, 0x02, 0x00, 0x01))
        assertTrue(SwaglightParsers.parseDeviceInfo(shortInfo) is ProtocolResult.Failure)

        val errInfoArgs = ByteArray(10)
        errInfoArgs[0] = 0x0B // DEVICE_IN_SLEEP error
        val errInfoFrame = ProtocolFrame(byteArrayOf(0x01, 0x02, 0x02, 0x02) + errInfoArgs)
        assertTrue(SwaglightParsers.parseDeviceInfo(errInfoFrame) is ProtocolResult.Failure)

        // All-zero slot is treated as empty
        val zeroSlotArgs = ByteArray(10 + 32)
        val zeroSlotInfo = (SwaglightParsers.parseDeviceInfo(ProtocolFrame(byteArrayOf(0x01, 0x02, 0x02, 0x02) + zeroSlotArgs)) as ProtocolResult.Success).value
        assertTrue(zeroSlotInfo.storedResourceIds.isEmpty())

        // Missing status byte & empty CMD 0x10 / non-unsolicited opcode
        val noStatus = ProtocolFrame(byteArrayOf(0x01, 0x01, 0x06, 0x04))
        assertTrue(SwaglightParsers.parseStatus(noStatus) is ProtocolResult.Failure)
        assertEquals(null, SwaglightParsers.parseUnsolicitedEvent(noStatus))
        val emptySpeed = ProtocolFrame(byteArrayOf(0x01, 0x01, 0x10, 0x00))
        assertEquals(UnsolicitedEvent.SpeedTelemetry(""), SwaglightParsers.parseUnsolicitedEvent(emptySpeed))

        // ProtocolFrame equals/hashCode/toString + BleFrameReassembler edge cases
        val f1 = ProtocolFrame(byteArrayOf(0x01, 0x01, 0x0B, 0x07))
        val f2 = ProtocolFrame(byteArrayOf(0x01, 0x01, 0x0B, 0x07))
        assertEquals(f1, f2)
        assertEquals(f1.hashCode(), f2.hashCode())
        assertTrue("0xb" in f1.toString())

        val reassembler = BleFrameReassembler(maxFrameBytes = 32)
        // Garbage + split header across packets + oversized claimed length
        val valid = SwaglightCommands.sleep()
        assertTrue(reassembler.feed(byteArrayOf(0x00, 0x11, 0x68)).isEmpty())
        val got = reassembler.feed(valid.copyOfRange(1, valid.size))
        assertEquals(1, got.size)
        assertTrue(got.first() is ProtocolResult.Success)
        val tooBig = reassembler.feed(byteArrayOf(0x68, 0x68, 0xFF.toByte(), 0x00))
        assertTrue(tooBig.single() is ProtocolResult.Failure)
    }
}
