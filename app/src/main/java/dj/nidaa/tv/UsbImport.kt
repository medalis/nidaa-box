package dj.nidaa.tv

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Import hors ligne par clé USB : lecture du fichier « .nidaa » exporté depuis le back-office
 * (Écrans › Préparer la clé USB). Le contenu (JSON) est transmis tel quel à la page web de l'écran.
 */
object UsbImport {
    private const val MAX_BYTES = 40L * 1024 * 1024

    /** Cherche le fichier .nidaa le plus récent à la racine de la clé (ou dans un dossier « Nidaa »). */
    fun findOnVolume(root: File): File? {
        val dirs = mutableListOf(root)
        root.listFiles()?.filter { it.isDirectory && it.name.equals("nidaa", ignoreCase = true) }?.let { dirs.addAll(it) }
        return dirs.flatMap { d -> d.listFiles()?.toList() ?: emptyList() }
            .filter { it.isFile && it.name.lowercase().endsWith(".nidaa") && it.length() in 1..MAX_BYTES }
            .maxByOrNull { it.lastModified() }
    }

    /** Tous les emplacements lisibles : clés USB / cartes SD (/storage/…) + mémoire de la box (Download). */
    fun volumeRoots(context: Context): List<File> {
        val out = LinkedHashSet<File>()
        File("/storage").listFiles()?.forEach { if (it.isDirectory && it.name != "emulated" && it.name != "self") out.add(it) }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            try {
                val sm = context.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager
                sm.storageVolumes.forEach { v -> v.directory?.let { out.add(it) } }
            } catch (e: Exception) { }
        }
        listOf("/mnt/usb", "/mnt/usb_storage", "/mnt/usbhost", "/mnt/udisk", "/mnt/sda", "/mnt/sdb").forEach { p ->
            val f = File(p)
            if (f.isDirectory) { out.add(f); f.listFiles()?.filter { it.isDirectory }?.forEach { out.add(it) } }
        }
        @Suppress("DEPRECATION")
        val internal = android.os.Environment.getExternalStorageDirectory()
        out.add(internal)
        out.add(File(internal, "Download"))
        return out.toList()
    }

    /** Tous les fichiers .nidaa trouvés (racine + un niveau de dossiers), du plus récent au plus ancien. */
    fun findAll(roots: List<File>): List<File> {
        val seen = HashSet<String>()
        val found = mutableListOf<File>()
        fun take(d: File) {
            d.listFiles()?.forEach { f ->
                if (f.isFile && f.name.lowercase().endsWith(".nidaa") && f.length() in 1..MAX_BYTES) {
                    val key = try { f.canonicalPath } catch (e: Exception) { f.absolutePath }
                    if (seen.add(key)) found.add(f)
                }
            }
        }
        for (root in roots) {
            try {
                take(root)
                root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" }?.take(60)?.forEach { take(it) }
            } catch (e: Exception) { }
        }
        return found.sortedByDescending { it.lastModified() }
    }

    fun readFile(file: File): String = file.readText(Charsets.UTF_8)

    fun readUri(context: Context, uri: Uri): String {
        val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Fichier illisible")
        return input.use { s ->
            val bytes = s.readBytes()
            if (bytes.size > MAX_BYTES) throw IllegalStateException("Fichier trop gros")
            String(bytes, Charsets.UTF_8)
        }
    }

    /** Vérifie rapidement qu'il s'agit bien d'un fichier d'écran Nidaa. */
    fun looksValid(json: String): Boolean = json.trimStart().startsWith("{") && json.contains("\"nidaa-screen\"")
}
