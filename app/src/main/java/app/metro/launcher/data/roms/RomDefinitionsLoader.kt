package app.metro.launcher.data.roms

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.metro.launcher.core.DefError
import app.metro.launcher.core.DefParse
import app.metro.launcher.core.RomRoot
import app.metro.launcher.core.parseDefinitions

/**
 * Loads the built-in `assets/emulators/default.ini`, merges an optional `Metro/emulators.ini` overlay from the first
 * ROM root (reporting an error instead of truncating if it exceeds 1 MB), and writes `Metro/emulators.default.ini`.
 */
internal class RomDefinitionsLoader(
    private val context: Context,
    private val resolver: ContentResolver,
    private val scanner: SafRomScanner,
) {
    fun load(roots: List<RomRoot>): DefParse {
        val base = parseDefinitions(readAsset(), BUILT_IN_SOURCE)
        val firstRoot = roots.firstOrNull() ?: return base
        return when (val overlay = readOverlay(firstRoot)) {
            OverlayRead.Absent -> base
            OverlayRead.TooLarge -> DefParse(
                base.defs,
                base.errors + DefError(OVERLAY_SOURCE, 1, "overlay exceeds ${OVERLAY_LIMIT / 1024} KB limit"),
            )
            is OverlayRead.Present -> {
                val parsed = parseDefinitions(overlay.text, OVERLAY_SOURCE, base.defs)
                DefParse(parsed.defs, base.errors + parsed.errors)
            }
        }
    }

    /** Writes `Metro/emulators.default.ini` into a freshly added root as a reference copy, never overwriting one. */
    fun writeReference(treeUri: Uri) {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val metro = scanner.children(treeUri, rootId).firstOrNull { it.isDir && it.name == METRO_DIR }?.id
            ?: DocumentsContract.createDocument(resolver, rootUri, DocumentsContract.Document.MIME_TYPE_DIR, METRO_DIR)
                ?.let { DocumentsContract.getDocumentId(it) }
            ?: return
        if (scanner.children(treeUri, metro).any { it.name == REFERENCE_NAME }) return
        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, metro)
        val file = DocumentsContract.createDocument(resolver, parent, "text/plain", REFERENCE_NAME) ?: return
        resolver.openOutputStream(file)?.use { it.write(readAsset().toByteArray()) }
    }

    private fun readAsset(): String = runCatching {
        context.assets.open(BUILT_IN_ASSET).bufferedReader().use { it.readText() }
    }.getOrDefault("")

    private sealed interface OverlayRead {
        data object Absent : OverlayRead
        data object TooLarge : OverlayRead
        data class Present(val text: String) : OverlayRead
    }

    private fun readOverlay(root: RomRoot): OverlayRead = runCatching {
        val treeUri = Uri.parse(root.treeUri)
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val metro = scanner.children(treeUri, rootId).firstOrNull { it.isDir && it.name == METRO_DIR }
            ?: return OverlayRead.Absent
        val file = scanner.children(treeUri, metro.id)
            .firstOrNull { !it.isDir && it.name == OVERLAY_NAME }
            ?: return OverlayRead.Absent
        when (val res = scanner.readTextStrict(treeUri, file.id, OVERLAY_LIMIT)) {
            is SafRomScanner.ReadResult.Ok -> OverlayRead.Present(res.text)
            SafRomScanner.ReadResult.TooLarge -> OverlayRead.TooLarge
            SafRomScanner.ReadResult.Error -> OverlayRead.Absent
        }
    }.getOrDefault(OverlayRead.Absent)

    private companion object {
        const val METRO_DIR = "Metro"
        const val OVERLAY_NAME = "emulators.ini"
        const val REFERENCE_NAME = "emulators.default.ini"
        const val BUILT_IN_ASSET = "emulators/default.ini"
        const val BUILT_IN_SOURCE = "assets/emulators/default.ini"
        const val OVERLAY_SOURCE = "Metro/emulators.ini"
        const val OVERLAY_LIMIT = 1 shl 20
    }
}
