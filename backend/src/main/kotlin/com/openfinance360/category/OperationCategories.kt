package com.openfinance360.category

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.NotFoundException
import com.openfinance360.common.args
import com.openfinance360.common.longOrNull
import com.openfinance360.importexport.Parsers
import com.openfinance360.list.ListService
import com.openfinance360.security.Ws
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.nio.charset.Charset

enum class CategoryKind { INCOME, EXPENSE }

/**
 * Operation category (budget): Income / Expense > Category > Subcategory. A subcategory has a
 * parent; its kind is its parent's. [effectiveFamilyId] is the family set on it, else its parent's.
 */
data class OperationCategory(
    val categoryId: Long,
    val parentId: Long?,
    val kind: CategoryKind,
    val name: String,
    val familyId: Long?,
    val effectiveFamilyId: Long?,
    val sortOrder: Int,
    val active: Boolean,
    val comment: String?,
    /** "Category" or "Category:Subcategory", as in QIF files. */
    val path: String,
    /** Split lines that use it (not its subcategories). */
    val usage: Int,
)

data class CategoryRequest(
    @field:NotBlank @field:Size(max = 120) val name: String,
    /** Ignored for a subcategory (it takes its parent's). */
    val kind: CategoryKind = CategoryKind.EXPENSE,
    val parentId: Long? = null,
    val familyId: Long? = null,
    val sortOrder: Int = 0,
    val active: Boolean = true,
    val comment: String? = null,
)

data class CategoryImportResult(val created: Int, val existing: Int)

@Service
class OperationCategoryService(private val jdbc: JdbcClient, private val lists: ListService) {
    fun list(workspaceId: Long): List<OperationCategory> =
        jdbc.sql(
            """select c.*, p.name as parent_name, coalesce(c.family_id, p.family_id) as effective_family_id,
                      (select count(*) from operation_split s where s.category_id = c.category_id) as usage
               from category c left join category p on p.category_id = c.parent_id
               where c.workspace_id = ? order by c.kind desc, coalesce(p.sort_order, c.sort_order), lower(coalesce(p.name, c.name)),
                     c.parent_id nulls first, c.sort_order, lower(c.name)""",
        ).param(workspaceId).query { rs, _ ->
            val parent = rs.getString("parent_name")
            OperationCategory(
                rs.getLong("category_id"), rs.longOrNull("parent_id"), CategoryKind.valueOf(rs.getString("kind")), rs.getString("name"),
                rs.longOrNull("family_id"), rs.longOrNull("effective_family_id"), rs.getInt("sort_order"), rs.getBoolean("active"),
                rs.getString("comment"), if (parent != null) "$parent:${rs.getString("name")}" else rs.getString("name"), rs.getInt("usage"),
            )
        }.list()

    fun get(workspaceId: Long, id: Long): OperationCategory =
        list(workspaceId).firstOrNull { it.categoryId == id } ?: throw NotFoundException("Category")

    /** Checks that the categories belong to the workspace. */
    fun requireAll(workspaceId: Long, ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val found = jdbc.sql("select count(*) from category where workspace_id = ? and category_id = any(?)")
            .args(workspaceId, ids.distinct().toTypedArray()).query(Int::class.java).single()
        if (found != ids.distinct().size) throw BadRequestException("invalid_category", "Unknown category")
    }

    private fun checkName(name: String) {
        if (name.contains(':')) throw BadRequestException("invalid_category_name", "A category name cannot contain ':'")
    }

    @Transactional
    fun create(ws: Ws, req: CategoryRequest): OperationCategory {
        checkName(req.name)
        req.familyId?.let { lists.requireOf(ws.workspaceId, "EXPENSE_FAMILY", it) }
        val kind = req.parentId?.let { parentFor(ws.workspaceId, it, null).kind } ?: req.kind
        val id = jdbc.sql(
            """insert into category (workspace_id, parent_id, kind, name, family_id, sort_order, active, comment, created_by, updated_by)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning category_id""",
        ).args(ws.workspaceId, req.parentId, kind.name, req.name.trim(), req.familyId, req.sortOrder, req.active, req.comment, ws.actor, ws.actor)
            .query(Long::class.java).single()
        return get(ws.workspaceId, id)
    }

    /** The parent of a subcategory: a top-level category of the workspace, not the category itself. */
    private fun parentFor(workspaceId: Long, parentId: Long, self: Long?): OperationCategory {
        val p = get(workspaceId, parentId)
        if (p.parentId != null) throw BadRequestException("category_depth", "A subcategory cannot have subcategories")
        if (p.categoryId == self) throw BadRequestException("category_parent", "A category cannot be its own parent")
        return p
    }

    @Transactional
    fun update(ws: Ws, id: Long, req: CategoryRequest): OperationCategory {
        checkName(req.name)
        val current = get(ws.workspaceId, id)
        req.familyId?.let { lists.requireOf(ws.workspaceId, "EXPENSE_FAMILY", it) }
        val children = list(ws.workspaceId).filter { it.parentId == id }
        val kind = if (req.parentId != null) {
            val p = parentFor(ws.workspaceId, req.parentId, id)
            if (children.isNotEmpty()) throw BadRequestException("category_depth", "Move or delete its subcategories first")
            p.kind
        } else req.kind
        jdbc.sql(
            """update category set parent_id = ?, kind = ?, name = ?, family_id = ?, sort_order = ?, active = ?, comment = ?,
               updated_at = now(), updated_by = ? where category_id = ? and workspace_id = ?""",
        ).args(req.parentId, kind.name, req.name.trim(), req.familyId, req.sortOrder, req.active, req.comment, ws.actor, id, ws.workspaceId).update()
        // Subcategories follow their category's kind.
        if (kind != current.kind) {
            jdbc.sql("update category set kind = ?, updated_at = now(), updated_by = ? where parent_id = ? and workspace_id = ?")
                .args(kind.name, ws.actor, id, ws.workspaceId).update()
        }
        return get(ws.workspaceId, id)
    }

    /**
     * Deletes a category and its subcategories. Split lines that use them move to [replaceWith]
     * (or become uncategorised when [uncategorise] is set); without either, a used category is refused.
     */
    @Transactional
    fun delete(ws: Ws, id: Long, replaceWith: Long?, uncategorise: Boolean) {
        get(ws.workspaceId, id)
        val ids = listOf(id) + list(ws.workspaceId).filter { it.parentId == id }.map { it.categoryId }
        if (replaceWith != null) {
            if (replaceWith in ids) throw BadRequestException("category_replace", "Choose a category outside the one deleted")
            requireAll(ws.workspaceId, listOf(replaceWith))
        }
        val used = jdbc.sql("select count(*) from operation_split where workspace_id = ? and category_id = any(?)")
            .args(ws.workspaceId, ids.toTypedArray()).query(Int::class.java).single()
        if (used > 0) {
            if (replaceWith == null && !uncategorise) throw BadRequestException("category_in_use", "$used operation lines use this category")
            jdbc.sql("update operation_split set category_id = ?, updated_at = now(), updated_by = ? where workspace_id = ? and category_id = any(?)")
                .args(replaceWith, ws.actor, ws.workspaceId, ids.toTypedArray()).update()
        }
        jdbc.sql("delete from category where category_id = ? and workspace_id = ?").args(id, ws.workspaceId).update()
    }

    /**
     * Finds the category for a QIF path ("Category" or "Category:Subcategory", deeper levels are
     * joined into the subcategory name), creating what is missing. An existing category of either
     * kind is reused; a new one takes [kind].
     */
    @Transactional
    fun resolvePath(ws: Ws, path: String, kind: CategoryKind, cache: MutableMap<String, Long> = mutableMapOf()): Long? {
        val parts = path.split(':').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val key = parts.joinToString(":") { it.lowercase() }
        cache[key]?.let { return it }
        val all = list(ws.workspaceId)
        val top = all.filter { it.parentId == null && it.name.equals(parts[0], true) }
            .sortedBy { if (it.kind == kind) 0 else 1 }.firstOrNull()
            ?: create(ws, CategoryRequest(parts[0], kind))
        val id = if (parts.size == 1) top.categoryId else {
            val subName = parts.drop(1).joinToString(" - ")
            all.firstOrNull { it.parentId == top.categoryId && it.name.equals(subName, true) }?.categoryId
                ?: create(ws, CategoryRequest(subName, top.kind, top.categoryId)).categoryId
        }
        cache[key] = id
        return id
    }

    /**
     * Category of a QIF transaction field, which may end with "/Class": the whole text when it is a
     * known category (names may contain '/'), else the part before the last '/' when that is known,
     * else the whole text, created.
     */
    @Transactional
    fun resolveQifField(ws: Ws, field: String, kind: CategoryKind, cache: MutableMap<String, Long> = mutableMapOf()): Long? {
        val known = list(ws.workspaceId).associate { it.path.lowercase() to it.categoryId }
        fun key(p: String) = p.split(':').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(":").lowercase()
        known[key(field)]?.let { return it }
        if (field.contains('/')) known[key(field.substringBeforeLast('/'))]?.let { return it }
        return resolvePath(ws, field, kind, cache)
    }

    /** Imports a QIF category list (!Type:Cat): creates the categories that do not exist yet. */
    @Transactional
    fun importQif(ws: Ws, text: String): CategoryImportResult {
        val before = list(ws.workspaceId).size
        fun norm(path: String) = path.split(':').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.let {
            if (it.size > 2) listOf(it[0], it.drop(1).joinToString(" - ")) else it
        }.joinToString(":")
        val known = list(ws.workspaceId).map { norm(it.path) }.toSet()
        val entries = Parsers.qifCategories(text)
        val cache = mutableMapOf<String, Long>()
        // Categories first, so a subcategory listed before its category still finds the right kind.
        for (e in entries.sortedBy { it.path.count { c -> c == ':' } }) {
            resolvePath(ws, e.path, if (e.income) CategoryKind.INCOME else CategoryKind.EXPENSE, cache)
        }
        val created = list(ws.workspaceId).size - before
        return CategoryImportResult(created, entries.map { norm(it.path) }.distinct().count { it in known })
    }
}

@RestController
@RequestMapping("/api/v1/categories")
class OperationCategoryController(private val categories: OperationCategoryService) {
    @GetMapping
    fun list(ws: Ws) = categories.list(ws.workspaceId)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(ws: Ws, @Valid @RequestBody req: CategoryRequest): OperationCategory {
        ws.requireNotReader()
        return categories.create(ws, req)
    }

    @PutMapping("/{id}")
    fun update(ws: Ws, @PathVariable id: Long, @Valid @RequestBody req: CategoryRequest): OperationCategory {
        ws.requireNotReader()
        return categories.update(ws, id, req)
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        ws: Ws, @PathVariable id: Long,
        @RequestParam(required = false) replaceWith: Long?,
        @RequestParam(defaultValue = "false") uncategorise: Boolean,
    ) {
        ws.requireNotReader()
        categories.delete(ws, id, replaceWith, uncategorise)
    }

    /** Imports a QIF category list (Microsoft Money, Quicken: !Type:Cat). */
    @PostMapping("/import", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun import(ws: Ws, @RequestPart("file") file: MultipartFile, @RequestParam(defaultValue = "UTF-8") encoding: String): CategoryImportResult {
        ws.requireNotReader()
        return categories.importQif(ws, String(file.bytes, Charset.forName(encoding)).removePrefix("﻿"))
    }
}
