package com.example.eslschrijver.design

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.util.UUID

/** Bewaart elk ontwerp in een eigen map met design.json en eventueel photo.jpg. */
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

    /** Een ontwerp zonder id wordt als nieuw ontwerp bewaard. */
    @Throws(IOException::class)
    fun save(design: Design, photo: Bitmap?): Design {
        val saved = design.copy(id = design.id ?: UUID.randomUUID().toString())
        val dir = File(root, saved.id!!)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Map niet gemaakt")
        val photoFile = File(dir, PHOTO)
        if (photo == null) {
            photoFile.delete()
        } else {
            photoFile.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }
        File(dir, DATA).writeText(saved.toJson())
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
        val photo = File(File(root, id), PHOTO)
        if (photo.isFile) photo.copyTo(File(dir, PHOTO))
        File(dir, DATA).writeText(copy.toJson())
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    private companion object {
        const val DATA = "design.json"
        const val PHOTO = "photo.jpg"
    }
}