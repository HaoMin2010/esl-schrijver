package com.example.eslschrijver.design

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Bewaart elk ontwerp in een eigen map met design.json, eventueel photo.jpg en losse afbeeldingen. */
class DesignStore(private val root: File) {

    fun list(): List<Design> = root.listFiles().orEmpty()
        .filter { File(it, DATA).isFile }
        .sortedByDescending { File(it, DATA).lastModified() }
        .mapNotNull { load(it.name) }

    fun load(id: String): Design? = try {
        Design.fromJson(id, File(File(root, id), DATA).readText())
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    fun loadPhoto(id: String): Bitmap? {
        val file = File(File(root, id), PHOTO)
        return if (file.isFile) BitmapFactory.decodeFile(file.path) else null
    }

    fun loadPictures(design: Design): Map<String, Bitmap> {
        val dir = File(root, design.id ?: return emptyMap())
        return design.pictures.mapNotNull { key ->
            BitmapFactory.decodeFile(File(dir, key + PICTURE).path)?.let { key to it }
        }.toMap()
    }

    /** Een ontwerp zonder id wordt als nieuw ontwerp bewaard. */
    @Throws(IOException::class)
    fun save(design: Design, photo: Bitmap?, pictures: Map<String, Bitmap> = emptyMap()): Design {
        val saved = design.copy(id = design.id ?: UUID.randomUUID().toString())
        val dir = File(root, saved.id!!)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Map niet gemaakt")
        val photoFile = File(dir, PHOTO)
        if (photo == null) {
            photoFile.delete()
        } else {
            photoFile.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }
        for (key in design.pictures) {
            val file = File(dir, key + PICTURE)
            val picture = pictures[key]
            // Een afbeelding verandert nooit; dezelfde sleutel is dus al goed bewaard.
            if (picture == null || file.isFile) continue
            val format = if (picture.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            file.outputStream().use { picture.compress(format, 92, it) }
        }
        File(dir, DATA).writeText(saved.toJson())
        dir.listFiles().orEmpty()
            .filter { it.name.endsWith(PICTURE) && it.name.removeSuffix(PICTURE) !in design.pictures }
            .forEach { it.delete() }
        return saved
    }

    @Throws(IOException::class)
    fun rename(id: String, name: String) {
        val design = load(id) ?: throw IOException("Ontwerp ontbreekt")
        File(File(root, id), DATA).writeText(design.copy(name = name).toJson())
    }

    @Throws(IOException::class)
    fun duplicate(id: String, name: String) {
        val design = load(id) ?: throw IOException("Ontwerp ontbreekt")
        val copy = design.copy(id = UUID.randomUUID().toString(), name = name)
        val dir = File(root, copy.id!!)
        if (!dir.mkdirs()) throw IOException("Map niet gemaakt")
        File(root, id).listFiles().orEmpty().filter { it.name != DATA }.forEach { it.copyTo(File(dir, it.name)) }
        File(dir, DATA).writeText(copy.toJson())
    }

    /** Schrijft een ontwerp met alle afbeeldingen naar een bestand om te delen. */
    @Throws(IOException::class)
    fun export(id: String, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            File(root, id).listFiles().orEmpty().forEach { file ->
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Voegt een gedeeld ontwerp toe. Het bestand kan van een ander komen, dus alleen het bekende telt. */
    @Throws(IOException::class)
    fun import(input: InputStream): Design {
        val files = HashMap<String, ByteArray>()
        var left = MAX_IMPORT
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val known = entry.name == DATA || entry.name == PHOTO ||
                    entry.name.endsWith(PICTURE) && Design.PICTURE_KEY.matches(entry.name.removeSuffix(PICTURE))
                if (!known) continue
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    left -= n
                    if (left < 0) throw IOException("Bestand te groot")
                    bytes.write(buffer, 0, n)
                }
                files[entry.name] = bytes.toByteArray()
            }
        }
        val json = files[DATA] ?: throw IOException("Geen ontwerp")
        val design = try {
            Design.fromJson("", String(json))
        } catch (e: JSONException) {
            throw IOException(e)
        }
        val pictures = design.pictures.mapNotNull { key -> files[key + PICTURE]?.let(::decode)?.let { key to it } }
        return save(design.copy(id = null), files[PHOTO]?.let(::decode), pictures.toMap())
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth !in 1..MAX_SIDE || size.outHeight !in 1..MAX_SIDE) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    private companion object {
        const val DATA = "design.json"
        const val PHOTO = "photo.jpg"
        const val PICTURE = ".img"
        const val MAX_IMPORT = 40_000_000
        const val MAX_SIDE = 2_048
    }
}