package app.metro.phone.model

/**
 * Deterministic 2D unit-grid layout engine for Windows Phone 8.1 / 10 Mobile Start screens (`4`, `6`, `8`, or `12`
 * unit columns). Supports `1x1`, `2x2`, `4x2`, and `4x4` spans, preferred horizontal column anchors, gravity
 * compaction, drag-and-drop index reordering, and inline **WP 8.1 Update 1 Live Folder** push-down drawers.
 */
object GridPacker {

    data class PlacedTile(
        val tile: StartTile,
        val indexInList: Int,
        val col: Int,
        val row: Int,
        val colSpan: Int,
        val rowSpan: Int,
    )

    data class PlacedFolderChild(
        val child: FolderChild,
        val col: Int,
        val row: Int,
        val colSpan: Int,
        val rowSpan: Int,
    )

    data class InlineFolderDrawer(
        val folderTile: StartTile,
        val folderKind: TileKind.LiveFolder,
        /** Unit column center `(col + colSpan / 2f)` of the parent folder tile so the caret `▲` points right at it. */
        val pointerCenterUnits: Float,
        val startRow: Int,
        val totalRows: Int,
        val childrenStartRow: Int,
        val children: List<PlacedFolderChild>,
    )

    data class InlineShutterDrawer(
        val tile: StartTile,
        val pointerCenterUnits: Float,
        val startRow: Int,
        val totalRows: Int,
    )

    data class PackedStartGrid(
        val columns: Int,
        val totalRows: Int,
        val tiles: List<PlacedTile>,
        val inlineFolder: InlineFolderDrawer? = null,
        val inlineShutter: InlineShutterDrawer? = null,
    )

    fun pack(
        tiles: List<StartTile>,
        columns: Int,
        allowLarge: Boolean = true,
        expandedFolderId: String? = null,
        expandedShutterId: String? = null,
    ): PackedStartGrid {
        val safeCols = columns.coerceIn(4, 16)
        val grid = Occupancy(safeCols)
        val basePlaced = ArrayList<PlacedTile>(tiles.size)

        var minRowBarrier = 0
        tiles.forEachIndexed { idx, tile ->
            val (w, h) = if (tile.kind is TileKind.SectionHeader) {
                safeCols to 1
            } else {
                clampSpan(tile.span, safeCols, allowLarge)
            }
            val preferred = if (tile.kind is TileKind.SectionHeader) {
                0
            } else {
                tile.preferredCol.takeIf { it in 0..(safeCols - w) }
            }
            val startAt = if (tile.kind is TileKind.SectionHeader) maxOf(minRowBarrier, grid.maxUsedRow) else minRowBarrier
            val (col, row) = grid.placeFirstFit(w, h, preferred, minRow = startAt)
            if (tile.kind is TileKind.SectionHeader) {
                minRowBarrier = row + h
            }
            basePlaced += PlacedTile(tile, idx, col, row, w, h)
        }

        val baseRows = grid.maxUsedRow
        val folderPlaced = expandedFolderId?.let { id ->
            basePlaced.firstOrNull { it.tile.id == id && it.tile.kind is TileKind.LiveFolder }
        }
        if (folderPlaced == null) {
            val shutterPlaced = expandedShutterId?.let { id ->
                basePlaced.firstOrNull {
                    it.tile.id == id &&
                        it.tile.kind !is TileKind.LiveFolder &&
                        it.tile.kind !is TileKind.SectionHeader &&
                        it.tile.kind !is TileKind.Widget
                }
            } ?: return PackedStartGrid(
                columns = safeCols,
                totalRows = baseRows,
                tiles = basePlaced,
                inlineFolder = null,
                inlineShutter = null,
            )

            // Same non-overlap fixpoint invariant as Live Folders so tall neighbors never overlap the shutter!
            var shutterStartRow = shutterPlaced.row + shutterPlaced.rowSpan
            var changedShutter = true
            while (changedShutter) {
                changedShutter = false
                for (p in basePlaced) {
                    if (p.row < shutterStartRow && p.row + p.rowSpan > shutterStartRow) {
                        shutterStartRow = p.row + p.rowSpan
                        changedShutter = true
                    }
                }
            }
            val shutterRows = if (safeCols >= 8) 5 else 4
            val shiftedShutterTiles = basePlaced.map { p ->
                if (p.row >= shutterStartRow) p.copy(row = p.row + shutterRows) else p
            }
            val finalShutterRows = maxOf(
                shutterStartRow + shutterRows,
                shiftedShutterTiles.maxOfOrNull { it.row + it.rowSpan } ?: 0,
            )
            return PackedStartGrid(
                columns = safeCols,
                totalRows = finalShutterRows,
                tiles = shiftedShutterTiles,
                inlineFolder = null,
                inlineShutter = InlineShutterDrawer(
                    tile = shutterPlaced.tile,
                    pointerCenterUnits = shutterPlaced.col + shutterPlaced.colSpan / 2f,
                    startRow = shutterStartRow,
                    totalRows = shutterRows,
                ),
            )
        }

        val folderKind = folderPlaced.tile.kind as TileKind.LiveFolder
        // Fixpoint expansion: advance drawerStartRow below any spanning tile (e.g., 4x4 neighbor) that starts above it
        // so the expanded inline drawer NEVER overlaps neighboring tall tiles or tiles below the folder!
        var drawerStartRow = folderPlaced.row + folderPlaced.rowSpan
        var changed = true
        while (changed) {
            changed = false
            for (p in basePlaced) {
                if (p.row < drawerStartRow && p.row + p.rowSpan > drawerStartRow) {
                    drawerStartRow = p.row + p.rowSpan
                    changed = true
                }
            }
        }

        // Pack the folder's own children inside a dedicated sub-grid of width `safeCols`.
        val childGrid = Occupancy(safeCols)
        val placedChildren = folderKind.children.map { child ->
            val (cw, ch) = clampSpan(child.span, safeCols, allowLarge = false)
            val (cc, cr) = childGrid.placeFirstFit(cw, ch, preferredCol = null)
            PlacedFolderChild(child, col = cc, row = cr, colSpan = cw, rowSpan = ch)
        }
        val headerUnits = 1
        val childrenRows = childGrid.maxUsedRow.coerceAtLeast(2)
        val drawerTotalRows = headerUnits + childrenRows + 1

        val shiftedTiles = basePlaced.map { p ->
            if (p.row >= drawerStartRow) {
                p.copy(row = p.row + drawerTotalRows)
            } else {
                p
            }
        }
        val finalRows = maxOf(
            drawerStartRow + drawerTotalRows,
            shiftedTiles.maxOfOrNull { it.row + it.rowSpan } ?: 0,
        )

        val drawer = InlineFolderDrawer(
            folderTile = folderPlaced.tile,
            folderKind = folderKind,
            pointerCenterUnits = folderPlaced.col + folderPlaced.colSpan / 2f,
            startRow = drawerStartRow,
            totalRows = drawerTotalRows,
            childrenStartRow = drawerStartRow + headerUnits,
            children = placedChildren.map { it.copy(row = drawerStartRow + headerUnits + it.row) },
        )

        return PackedStartGrid(
            columns = safeCols,
            totalRows = finalRows,
            tiles = shiftedTiles,
            inlineFolder = drawer,
        )
    }

    fun clampSpan(span: TileSpan, columns: Int, allowLarge: Boolean): Pair<Int, Int> {
        val effective = if (!allowLarge && span == TileSpan.LARGE) TileSpan.WIDE else span
        val w = effective.cols.coerceAtMost(columns)
        val h = effective.rows.coerceAtMost(if (allowLarge) 4 else 2)
        return w to h
    }

    /**
     * Moves [tileId] to the list slot nearest `(targetCol, targetRow)` in [packed], updating `preferredCol` so
     * horizontal placement on `1x1` / `2x2` grids tracks the user's finger accurately.
     */
    fun reorderByGridDrop(
        tiles: List<StartTile>,
        tileId: String,
        targetCol: Int,
        targetRow: Int,
        columns: Int,
        allowLarge: Boolean,
    ): List<StartTile> {
        val fromIdx = tiles.indexOfFirst { it.id == tileId }
        if (fromIdx < 0) return tiles
        val moving = tiles[fromIdx]
        val (w, _) = if (moving.kind is TileKind.SectionHeader) {
            columns to 1
        } else {
            clampSpan(moving.span, columns, allowLarge)
        }
        val clampedCol = targetCol.coerceIn(0, (columns - w).coerceAtLeast(0))
        val clampedRow = targetRow.coerceAtLeast(0)

        val without = ArrayList<StartTile>(tiles.size - 1)
        for (i in tiles.indices) if (i != fromIdx) without += tiles[i]

        val probe = pack(without, columns, allowLarge)
        var insertAt = without.size
        for (p in probe.tiles) {
            val centerRow = p.row + p.rowSpan / 2f
            val centerCol = p.col + p.colSpan / 2f
            if (clampedRow < centerRow - 0.45f || (clampedRow <= centerRow + 0.45f && clampedCol < centerCol)) {
                insertAt = p.indexInList
                break
            }
        }
        val out = ArrayList<StartTile>(tiles.size)
        out.addAll(without.subList(0, insertAt))
        out.add(moving.copy(preferredCol = clampedCol))
        out.addAll(without.subList(insertAt, without.size))
        return out
    }

    private class Occupancy(private val cols: Int) {
        private val rows = ArrayList<BooleanArray>(32)
        var maxUsedRow: Int = 0
            private set

        private fun ensureRow(r: Int) {
            while (rows.size <= r) rows += BooleanArray(cols)
        }

        private fun fits(col: Int, row: Int, w: Int, h: Int): Boolean {
            if (col < 0 || col + w > cols || row < 0) return false
            ensureRow(row + h - 1)
            for (dy in 0 until h) {
                val line = rows[row + dy]
                for (dx in 0 until w) {
                    if (line[col + dx]) return false
                }
            }
            return true
        }

        private fun occupy(col: Int, row: Int, w: Int, h: Int) {
            ensureRow(row + h - 1)
            for (dy in 0 until h) {
                val line = rows[row + dy]
                for (dx in 0 until w) line[col + dx] = true
            }
            maxUsedRow = maxOf(maxUsedRow, row + h)
        }

        fun placeFirstFit(w: Int, h: Int, preferredCol: Int?, minRow: Int = 0): Pair<Int, Int> {
            var r = minRow.coerceAtLeast(0)
            while (true) {
                // If caller gave a preferred column and that slot is open on the earliest reachable row without
                // floating above an empty chasm, honor it; otherwise scan left-to-right on row `r`.
                if (preferredCol != null && fits(preferredCol, r, w, h)) {
                    // Only honor preferredCol if row `r` already has at least one occupied cell OR `r == maxUsedRow`
                    // (prevents creating permanent vertical gaps while still allowing right-aligned small/medium tiles).
                    val rowHasPeer = r == 0 || (r < rows.size && rows[r].any { it })
                    if (rowHasPeer) {
                        occupy(preferredCol, r, w, h)
                        return preferredCol to r
                    }
                }
                for (c in 0..(cols - w)) {
                    if (fits(c, r, w, h)) {
                        occupy(c, r, w, h)
                        return c to r
                    }
                }
                r++
            }
        }
    }
}
