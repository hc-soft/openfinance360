package com.openfinance360.common

import java.math.BigDecimal
import java.sql.ResultSet
import java.time.LocalDate
import java.time.OffsetDateTime

fun ResultSet.longOrNull(col: String): Long? = getLong(col).let { if (wasNull()) null else it }
fun ResultSet.intOrNull(col: String): Int? = getInt(col).let { if (wasNull()) null else it }
fun ResultSet.date(col: String): LocalDate = getObject(col, LocalDate::class.java)
fun ResultSet.dateOrNull(col: String): LocalDate? = getObject(col, LocalDate::class.java)
fun ResultSet.decimal(col: String): BigDecimal = getBigDecimal(col)
fun ResultSet.decimalOrNull(col: String): BigDecimal? = getBigDecimal(col)
fun ResultSet.timestamp(col: String): OffsetDateTime? = getObject(col, OffsetDateTime::class.java)
fun ResultSet.stringArray(col: String): List<String> =
    (getArray(col)?.array as? Array<*>)?.map { it.toString() } ?: emptyList()
fun ResultSet.longArray(col: String): List<Long> =
    (getArray(col)?.array as? Array<*>)?.map { (it as Number).toLong() } ?: emptyList()

/** Positional parameters that may be null. */
fun org.springframework.jdbc.core.simple.JdbcClient.StatementSpec.args(vararg values: Any?) =
    params(values.toList())
