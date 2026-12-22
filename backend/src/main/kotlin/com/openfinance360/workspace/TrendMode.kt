package com.openfinance360.workspace

/**
 * Trend line of the charts, drawn by the web app: smoothed over a tenth (SHORT), a quarter (MEDIUM) or half (LONG)
 * of the period shown, a straight line (LINEAR), or no trend at all (OFF).
 */
enum class TrendMode { OFF, SHORT, MEDIUM, LONG, LINEAR }
