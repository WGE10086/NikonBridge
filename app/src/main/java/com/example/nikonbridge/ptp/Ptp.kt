package com.example.nikonbridge.ptp

import java.io.IOException

/**
 * PTP / PTP-IP wire constants.
 *
 * Based on ISO 15740 (PTP), the PTP-IP transport spec (CIPA DC-005), and
 * Nikon vendor operation codes published in the open-source AeroShutter
 * project (MIT). This is an independent implementation written for NikonBridge.
 */
object Ptp {
    const val PORT = 15740

    // ---- PTP/IP packet types -------------------------------------------------
    const val PKT_INIT_COMMAND_REQUEST = 1
    const val PKT_INIT_COMMAND_ACK = 2
    const val PKT_INIT_EVENT_REQUEST = 3
    const val PKT_INIT_EVENT_ACK = 4
    const val PKT_INIT_FAIL = 5
    const val PKT_OPERATION_REQUEST = 6
    const val PKT_OPERATION_RESPONSE = 7
    const val PKT_EVENT = 8
    const val PKT_START_DATA = 9
    const val PKT_DATA = 10
    const val PKT_END_DATA = 12
    const val PKT_PROBE_REQUEST = 16
    const val PKT_PROBE_RESPONSE = 17
    const val HEADER_SIZE = 8

    // ---- Standard PTP operations ---------------------------------------------
    const val OP_GET_DEVICE_INFO = 0x1001
    const val OP_OPEN_SESSION = 0x1002
    const val OP_CLOSE_SESSION = 0x1003
    const val OP_GET_STORAGE_IDS = 0x1004
    const val OP_GET_STORAGE_INFO = 0x1005
    const val OP_GET_OBJECT_HANDLES = 0x1007
    const val OP_GET_OBJECT_INFO = 0x1008
    const val OP_GET_OBJECT = 0x1009
    const val OP_GET_THUMB = 0x100A
    const val OP_DELETE_OBJECT = 0x100B
    const val OP_GET_DEVICE_PROP_DESC = 0x1014
    const val OP_GET_DEVICE_PROP_VALUE = 0x1015
    const val OP_SET_DEVICE_PROP_VALUE = 0x1016
    const val OP_GET_PARTIAL_OBJECT = 0x101B

    // ---- Nikon vendor operations ---------------------------------------------
    const val OP_NIKON_GET_LARGE_THUMB = 0x90C4
    const val OP_NIKON_SET_TRANSFER_LIST_LOCK = 0x9407
    const val OP_NIKON_GET_TRANSFER_LIST = 0x9408
    const val OP_NIKON_PAIRING_MODE = 0x9439       // 9 = enter, 13 = leave
    const val OP_NIKON_GET_PAIRING_CODE = 0x952B
    const val OP_NIKON_COMPLETE_PAIRING = 0x935A   // 0x2001 accept / 0x2002 reject
    const val OP_NIKON_CAPTURE_RELEASE = 0x9207
    const val OP_NIKON_START_LIVE_VIEW = 0x9201
    const val OP_NIKON_CHANGE_CAMERA_MODE = 0x90C2 // 0 = body / 1 = host
    const val OP_NIKON_END_LIVE_VIEW = 0x9202
    const val OP_NIKON_GET_LIVE_VIEW_IMAGE = 0x9203
    const val OP_NIKON_GET_LIVE_VIEW_IMAGE_EX = 0x9428
    const val OP_NIKON_DEVICE_READY_CAPTURE = 0x90C8
    const val OP_NIKON_CAPTURE_TO_SDRAM = 0x90C0
    const val OP_NIKON_GET_VENDOR_STORAGE_IDS = 0x9209
    const val OP_NIKON_AF_DRIVE = 0x90C1
    const val OP_NIKON_CHANGE_AF_AREA = 0x9205
    const val OP_NIKON_CHANGE_APPLICATION_MODE = 0x9435 // 1 = host control
    const val OP_NIKON_GET_EVENT = 0x90C7

    // ---- Device properties ---------------------------------------------------
    const val PROP_LIVE_VIEW_IMAGE_SIZE = 0xD1AC   // 1=QVGA 2=VGA 3=XGA
    const val PROP_LIVE_VIEW_IMAGE_COMPRESSION = 0xD1BC // 0=Basic..5=Fine
    const val PROP_LIVE_VIEW_SELECTOR = 0xD1A6     // 0=still 1=video
    const val PROP_BATTERY_LEVEL = 0x5001
    const val PROP_EXPOSURE_BIAS = 0x5009
    const val PROP_WHITE_BALANCE = 0x5005
    const val PROP_ISO = 0x500F
    const val PROP_APERTURE = 0x5007
    const val PROP_SHUTTER = 0x500D
    const val PROP_EXPOSURE_PROGRAM = 0x500E
    const val PROP_DRIVE_MODE = 0x5013

    // ---- Capture / response / event codes ------------------------------------
    const val NIKON_CAPTURE_NO_AF = -1
    const val NIKON_RELEASE_TO_CARD = 0
    const val NIKON_RELEASE_TO_SDRAM = 1

    const val RESP_OK = 0x2001
    const val RESP_GENERAL_ERROR = 0x2002
    const val RESP_SESSION_NOT_OPEN = 0x2003
    const val RESP_OPERATION_NOT_SUPPORTED = 0x2005
    const val RESP_INCOMPLETE_TRANSFER = 0x2007
    const val RESP_ACCESS_DENIED = 0x200F
    const val RESP_DEVICE_BUSY = 0x2019
    const val RESP_INVALID_PARAMETER = 0x201D
    const val RESP_SESSION_ALREADY_OPEN = 0x201E

    const val EVENT_OBJECT_ADDED = 0x4002
    const val EVENT_OBJECT_ADDED_IN_SDRAM = 0xC101

    const val FORMAT_ASSOCIATION = 0x3001
    const val FORMAT_UNDEFINED = 0x3000
    const val FORMAT_NEF = 0xB101
    const val FORMAT_JPEG = 0x3801

    const val ALL_FORMATS = 0
    const val ALL_HANDLES = 0
}

class PtpException(
    val operation: Int,
    val code: Int,
    message: String = "PTP ${hex4(operation)} failed: ${responseName(code)}"
) : IOException(message)

class PtpLinkException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun hex4(v: Int) = "0x%04X".format(v and 0xFFFF)

internal fun responseName(code: Int) = when (code) {
    Ptp.RESP_OK -> "OK"
    Ptp.RESP_GENERAL_ERROR -> "GeneralError"
    Ptp.RESP_SESSION_NOT_OPEN -> "SessionNotOpen"
    Ptp.RESP_OPERATION_NOT_SUPPORTED -> "OperationNotSupported"
    Ptp.RESP_INCOMPLETE_TRANSFER -> "IncompleteTransfer"
    Ptp.RESP_ACCESS_DENIED -> "AccessDenied"
    Ptp.RESP_DEVICE_BUSY -> "DeviceBusy"
    Ptp.RESP_INVALID_PARAMETER -> "InvalidParameter"
    Ptp.RESP_SESSION_ALREADY_OPEN -> "SessionAlreadyOpen"
    else -> "Response(${hex4(code)})"
}
