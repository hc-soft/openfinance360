package com.openfinance360.history

import com.openfinance360.common.args
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.time.LocalDate

/**
 * Positions whose daily history must be recomputed from a date. Requests are merged per position
 * (earliest date wins) and processed in the background by [HistoryService].
 */
@Service
class RecomputeQueue(private val jdbc: JdbcClient) {
    private val epoch = LocalDate.of(1900, 1, 1)

    /** [from] null = whole history. */
    fun enqueuePosition(workspaceId: Long, positionId: Long, from: LocalDate?) {
        jdbc.sql(
            """insert into recompute_request (workspace_id, position_id, from_date) values (?, ?, ?)
               on conflict (position_id) do update set from_date = least(recompute_request.from_date, excluded.from_date), updated_at = now()""",
        ).args(workspaceId, positionId, from ?: epoch).update()
    }

    fun enqueueAsset(workspaceId: Long, assetId: Long, from: LocalDate?) {
        jdbc.sql(
            """insert into recompute_request (workspace_id, position_id, from_date)
               select workspace_id, position_id, ? from position where asset_id = ? and workspace_id = ?
               on conflict (position_id) do update set from_date = least(recompute_request.from_date, excluded.from_date), updated_at = now()""",
        ).args(from ?: epoch, assetId, workspaceId).update()
    }

    data class Request(val id: Long, val workspaceId: Long, val positionId: Long, val from: LocalDate?)

    /** Takes the pending requests (removes them). */
    fun take(limit: Int = 200): List<Request> =
        jdbc.sql(
            """delete from recompute_request where recompute_request_id in
               (select recompute_request_id from recompute_request order by created_at limit ? for update skip locked)
               returning recompute_request_id, workspace_id, position_id, from_date""",
        ).param(limit).query { rs, _ ->
            val d = rs.getObject(4, LocalDate::class.java)
            Request(rs.getLong(1), rs.getLong(2), rs.getLong(3), d.takeIf { it != epoch })
        }.list()

    fun pending(workspaceId: Long): Int =
        jdbc.sql("select count(*) from recompute_request where workspace_id = ?").param(workspaceId).query(Int::class.java).single()
}
