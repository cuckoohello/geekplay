package com.geekplay.airplay

/** Signals malformed RTSP framing or a header/body that exceeds the parser's bounds. */
class RtspProtocolException(message: String) : IllegalArgumentException(message)
