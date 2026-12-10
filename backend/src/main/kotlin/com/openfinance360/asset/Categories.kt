package com.openfinance360.asset

import com.openfinance360.common.BadRequestException
import com.openfinance360.common.args
import com.openfinance360.list.ListService
import com.openfinance360.security.Ws
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service

/**
 * Asset categories: values of the TAG list, each belonging to a dimension (TAG_DIMENSION value),
 * e.g. purpose = emergency fund, risk level = defensive. An asset holds at most one value per
 * dimension; a position may override its asset's value for a dimension.
 */
@Service
class CategoryService(private val jdbc: JdbcClient, private val lists: ListService) {
    /** Tag id -> dimension id, for the tags of the workspace that belong to a dimension. */
    fun dimensions(workspaceId: Long): Map<Long, Long> =
        lists.values(workspaceId, "TAG").mapNotNull { v -> v.parentId?.let { v.listValueId to it } }.toMap()

    /** Checks the tags and returns them by dimension; two values of the same dimension are refused. */
    fun validate(workspaceId: Long, tagIds: Collection<Long>): Map<Long, Long> {
        val dims = dimensions(workspaceId)
        val byDim = mutableMapOf<Long, Long>()
        for (tag in tagIds.distinct()) {
            val dim = dims[tag] ?: throw BadRequestException("invalid_list_value", "Invalid TAG")
            if (byDim.put(dim, tag) != null) throw BadRequestException("one_tag_per_category", "Choose one value per category")
        }
        return byDim
    }

    fun setAssetTags(ws: Ws, assetId: Long, tagIds: Collection<Long>) =
        replace(ws, "asset_tag", "asset_id", assetId, validate(ws.workspaceId, tagIds))

    fun setPositionTags(ws: Ws, positionId: Long, tagIds: Collection<Long>) =
        replace(ws, "position_tag", "position_id", positionId, validate(ws.workspaceId, tagIds))

    private fun replace(ws: Ws, table: String, column: String, id: Long, byDim: Map<Long, Long>) {
        jdbc.sql("delete from $table where $column = ? and workspace_id = ?").args(id, ws.workspaceId).update()
        for ((dim, tag) in byDim) {
            jdbc.sql("insert into $table (workspace_id, $column, dimension_id, tag_id, created_by, updated_by) values (?, ?, ?, ?, ?, ?)")
                .args(ws.workspaceId, id, dim, tag, ws.actor, ws.actor).update()
        }
    }

    companion object {
        /** SQL expression: tag ids of the asset aliased `a`. */
        const val ASSET_TAGS = "array(select t.tag_id from asset_tag t where t.asset_id = a.asset_id order by t.dimension_id)"

        /** SQL expression: tag ids set on the position aliased `p` itself. */
        const val POSITION_OVERRIDES = "array(select t.tag_id from position_tag t where t.position_id = p.position_id order by t.dimension_id)"

        /** SQL expression: effective tag ids of the position aliased `p` (its own value, else its asset's, per dimension). */
        const val POSITION_TAGS = """array(select coalesce(pt.tag_id, at.tag_id) from
            (select dimension_id from asset_tag where asset_id = p.asset_id union select dimension_id from position_tag where position_id = p.position_id) d
            left join asset_tag at on at.asset_id = p.asset_id and at.dimension_id = d.dimension_id
            left join position_tag pt on pt.position_id = p.position_id and pt.dimension_id = d.dimension_id
            order by d.dimension_id)"""
    }
}
