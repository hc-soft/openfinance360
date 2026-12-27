package com.openfinance360.importexport

import com.openfinance360.category.CategoryKind
import com.openfinance360.category.OperationCategoryService
import com.openfinance360.operation.SplitRequest
import com.openfinance360.security.Ws
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** Turns the categories read from a file (QIF, Microsoft Money) into the category lines of an operation. */
@Component
class ImportedCategories(private val categories: OperationCategoryService) {
    /**
     * Category lines of an imported line: its splits (a remainder line keeps the total right when
     * the file's splits do not add up), else its single category. Missing categories are created, as
     * income for money in and expense for money out.
     */
    fun splits(ws: Ws, amount: BigDecimal, category: String?, splits: List<ParsedSplit>, cache: MutableMap<String, Long>): List<SplitRequest>? {
        fun kind(a: BigDecimal) = if (a.signum() > 0) CategoryKind.INCOME else CategoryKind.EXPENSE
        if (splits.isNotEmpty()) {
            val lines = splits.map { SplitRequest(it.category?.let { c -> categories.resolveQifField(ws, c, kind(it.amount), cache) }, it.amount, it.memo) }
            val rest = amount - splits.fold(BigDecimal.ZERO) { a, s -> a + s.amount }
            return if (rest.setScale(2, java.math.RoundingMode.HALF_EVEN).signum() == 0) lines else lines + SplitRequest(null, rest, null)
        }
        val c = category ?: return null
        return listOf(SplitRequest(categories.resolveQifField(ws, c, kind(amount), cache), null, null))
    }
}
