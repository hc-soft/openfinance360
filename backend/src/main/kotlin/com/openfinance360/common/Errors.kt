package com.openfinance360.common

import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

open class ApiException(val status: HttpStatus, val code: String, message: String) : RuntimeException(message)
class NotFoundException(what: String) : ApiException(HttpStatus.NOT_FOUND, "not_found", "$what not found")
class ForbiddenException(message: String = "Access denied") : ApiException(HttpStatus.FORBIDDEN, "forbidden", message)
class BadRequestException(code: String, message: String) : ApiException(HttpStatus.BAD_REQUEST, code, message)

fun <T> T?.orNotFound(what: String): T = this ?: throw NotFoundException(what)

@RestControllerAdvice
class ErrorHandler {
    @ExceptionHandler(ApiException::class)
    fun api(e: ApiException): ProblemDetail = ProblemDetail.forStatusAndDetail(e.status, e.message ?: "").apply {
        setProperty("code", e.code)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun invalid(e: MethodArgumentNotValidException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request").apply {
            setProperty("code", "validation")
            setProperty("errors", e.bindingResult.fieldErrors.associate { it.field to (it.defaultMessage ?: "invalid") })
        }

    @ExceptionHandler(DataIntegrityViolationException::class)
    fun integrity(e: DataIntegrityViolationException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The change conflicts with existing data").apply {
            setProperty("code", "conflict")
        }
}
