package ua.tileroid.core

/** Графічний формат тайла 8×8. get/set працюють з масивом байтів, b — початок тайла. */
abstract class TileFormat(val id: String, val title: String, val bpp: Int, val bytesPerTile: Int) {
    val colors: Int get() = 1 shl bpp
    /** Коротка назва для кнопки: «4bpp GBA», «2bpp NES», «1bpp моно». */
    val short: String get() = title.replace(" — ", " ").substringBefore(" /").substringBefore(" (")
    /** Дуже коротка назва для кнопки на вузькому екрані телефона. */
    val tiny: String get() = when (id) {
        "1bpp" -> "1bpp"; "2gb" -> "2bpp GB"; "2nes" -> "2bpp NES"; "2lin" -> "2bpp лін."; "2ngp" -> "2bpp NGP"
        "3snes" -> "3bpp SNES"; "4gba" -> "4bpp GBA"; "4md" -> "4bpp MD"; "4snes" -> "4bpp SNES"; "4sms" -> "4bpp SMS"
        "8gba" -> "8bpp GBA"; "8snes" -> "8bpp SNES"; "8m7" -> "Mode 7"; else -> short
    }
    abstract fun get(d: ByteArray, b: Int, x: Int, y: Int): Int
    abstract fun set(d: ByteArray, b: Int, x: Int, y: Int, v: Int)
    override fun toString() = title
}

/** Бітплощинні формати (GB, NES, SNES, PC Engine): кожен біт кольору лежить в окремій «площині». */
class PlanarFormat(
    id: String, title: String, bpp: Int, bytes: Int,
    private val addr: (y: Int, plane: Int) -> Int,
) : TileFormat(id, title, bpp, bytes) {
    override fun get(d: ByteArray, b: Int, x: Int, y: Int): Int {
        val s = 7 - x
        var v = 0
        for (i in 0 until bpp) v = v or (((d[b + addr(y, i)].toInt() shr s) and 1) shl i)
        return v
    }

    override fun set(d: ByteArray, b: Int, x: Int, y: Int, v: Int) {
        val m = 1 shl (7 - x)
        for (i in 0 until bpp) {
            val a = b + addr(y, i)
            val old = d[a].toInt()
            d[a] = (if ((v shr i) and 1 != 0) old or m else old and m.inv()).toByte()
        }
    }
}

/** Лінійні формати (GBA, NDS, Sega): пікселі йдуть підряд, по кілька в байті. */
class LinearFormat(id: String, title: String, bpp: Int, private val lowFirst: Boolean) :
    TileFormat(id, title, bpp, 8 * bpp) {
    private val ppb = 8 / bpp
    private val mask = (1 shl bpp) - 1

    private fun shift(i: Int): Int {
        val k = i % ppb
        return if (lowFirst) k * bpp else (ppb - 1 - k) * bpp
    }

    override fun get(d: ByteArray, b: Int, x: Int, y: Int): Int {
        val i = y * 8 + x
        return (d[b + ((i * bpp) shr 3)].toInt() shr shift(i)) and mask
    }

    override fun set(d: ByteArray, b: Int, x: Int, y: Int, v: Int) {
        val i = y * 8 + x
        val a = b + ((i * bpp) shr 3)
        val s = shift(i)
        d[a] = ((d[a].toInt() and (mask shl s).inv()) or ((v and mask) shl s)).toByte()
    }
}

/**
 * SNES Mode 7: тайли 8×8 по 8 біт, але кожен байт пікселя чергується з байтом мапи
 * (пара байтів: спершу мапа, потім піксель). Байти мапи при записі не змінюються.
 */
class Mode7Format : TileFormat("8m7", "8bpp — SNES Mode 7 (з мапою)", 8, 128) {
    override fun get(d: ByteArray, b: Int, x: Int, y: Int): Int = d[b + 2 * (y * 8 + x) + 1].toInt() and 0xFF
    override fun set(d: ByteArray, b: Int, x: Int, y: Int, v: Int) { d[b + 2 * (y * 8 + x) + 1] = v.toByte() }
}

object Formats {
    val all: List<TileFormat> = listOf(
        PlanarFormat("1bpp", "1bpp — моно (шрифти)", 1, 8) { y, _ -> y },
        PlanarFormat("2gb", "2bpp — GB / GBC / SNES", 2, 16) { y, i -> 2 * y + i },
        PlanarFormat("2nes", "2bpp — NES / Famicom", 2, 16) { y, i -> y + 8 * i },
        LinearFormat("2lin", "2bpp — NDS / GBA лінійний", 2, true),
        LinearFormat("2ngp", "2bpp — Neo Geo Pocket / VB", 2, false),
        PlanarFormat("3snes", "3bpp — SNES", 3, 24) { y, i -> if (i < 2) 2 * y + i else 16 + y },
        LinearFormat("4gba", "4bpp — GBA / NDS", 4, true),
        LinearFormat("4md", "4bpp — Sega Genesis / MD / MSX2", 4, false),
        PlanarFormat("4snes", "4bpp — SNES / PC Engine", 4, 32) { y, i -> 16 * (i shr 1) + 2 * y + (i and 1) },
        PlanarFormat("4sms", "4bpp — Sega Master System / GG", 4, 32) { y, i -> 4 * y + i },
        LinearFormat("8gba", "8bpp — GBA / NDS", 8, true),
        PlanarFormat("8snes", "8bpp — SNES", 8, 64) { y, i -> 16 * (i shr 1) + 2 * y + (i and 1) },
        Mode7Format(),
    )

    fun byId(id: String): TileFormat = all.firstOrNull { it.id == id } ?: all.first { it.id == "4gba" }
}

object TileRender {
    const val EMPTY = 0xFF1A1A1A.toInt()

    /** Номер першого кольору палітри для ряду палітри. */
    fun palBase(f: TileFormat, palRow: Int): Int = if (f.bpp >= 8) 0 else (palRow * f.colors) and 0xFF

    /**
     * Малює сітку тайлів cols×rows, починаючи з offset. Повертає ARGB-пікселі
     * розміром (cols*8)×(rows*8).
     */
    fun render(
        buf: Buf, offset: Int, f: TileFormat, cols: Int, rows: Int,
        pal: IntArray, palRow: Int, out: IntArray = IntArray(cols * 8 * rows * 8),
    ): IntArray {
        val w = cols * 8
        val n = cols * rows
        val bpt = f.bytesPerTile
        val data = buf.read(offset, n * bpt)
        val avail = (buf.size - offset).coerceAtLeast(0)
        val pb = palBase(f, palRow)
        for (t in 0 until n) {
            val tx = (t % cols) * 8
            val ty = (t / cols) * 8
            val b = t * bpt
            val inside = offset >= 0 && b + bpt <= avail
            for (y in 0 until 8) {
                val row = (ty + y) * w + tx
                for (x in 0 until 8) {
                    out[row + x] = if (inside) pal[(pb + f.get(data, b, x, y)) and 0xFF]
                    else if ((x xor y) and 4 == 0) EMPTY else 0xFF222222.toInt()
                }
            }
        }
        return out
    }

    /** Пікселі одного тайла (64 індекси). */
    fun tileIndices(buf: Buf, off: Int, f: TileFormat): IntArray {
        val d = buf.read(off, f.bytesPerTile)
        return IntArray(64) { f.get(d, 0, it % 8, it / 8) }
    }

    /** Кодує 64 індекси в байти тайла. */
    fun encodeTile(f: TileFormat, idx: IntArray): ByteArray {
        val d = ByteArray(f.bytesPerTile)
        for (i in 0 until 64) f.set(d, 0, i % 8, i / 8, idx[i])
        return d
    }

    /** Найближчий колір палітри (для імпорту картинок). */
    fun nearest(argb: Int, pal: IntArray, from: Int, count: Int): Int {
        if ((argb ushr 24) < 128) return 0
        val r = (argb shr 16) and 255; val g = (argb shr 8) and 255; val b = argb and 255
        var best = 0; var bestD = Int.MAX_VALUE
        for (i in 0 until count) {
            val c = pal[(from + i) and 0xFF]
            val dr = r - ((c shr 16) and 255); val dg = g - ((c shr 8) and 255); val db = b - (c and 255)
            val d = 2 * dr * dr + 4 * dg * dg + 3 * db * db
            if (d < bestD) { bestD = d; best = i; if (d == 0) break }
        }
        return best
    }
}

/** Тайлова мапа (як у GBA/NDS: 16 біт на клітинку — номер тайла, віддзеркалення, палітра). */
object Tilemap {
    enum class Kind(val title: String) {
        GBA16("GBA / NDS (16 біт)"),
        BYTE8("1 байт = номер тайла"),
        SNES16("SNES (16 біт)"),
    }

    fun render(
        buf: Buf, mapOff: Int, mapW: Int, mapH: Int, kind: Kind,
        tilesBuf: Buf, tilesOff: Int, f: TileFormat, pal: IntArray, palRowDefault: Int,
    ): IntArray {
        val w = mapW * 8
        val out = IntArray(w * mapH * 8)
        val bpt = f.bytesPerTile
        val m = buf.read(mapOff, mapW * mapH * (if (kind == Kind.BYTE8) 1 else 2))
        fun u16(i: Int) = (m[i].toInt() and 255) or ((m[i + 1].toInt() and 255) shl 8)
        for (my in 0 until mapH) for (mx in 0 until mapW) {
            val cell = my * mapW + mx
            var tile: Int; var hf = false; var vf = false; var pr = palRowDefault
            when (kind) {
                Kind.GBA16 -> {
                    val v = u16(cell * 2)
                    tile = v and 0x3FF; hf = v and 0x400 != 0; vf = v and 0x800 != 0
                    if (f.bpp < 8) pr = (v shr 12) and 15
                }
                Kind.SNES16 -> {
                    val v = u16(cell * 2)
                    tile = v and 0x3FF; pr = (v shr 10) and 7; hf = v and 0x4000 != 0; vf = v and 0x8000 != 0
                }
                Kind.BYTE8 -> tile = m[cell].toInt() and 255
            }
            val d = tilesBuf.read(tilesOff + tile * bpt, bpt)
            val pb = TileRender.palBase(f, pr)
            for (y in 0 until 8) for (x in 0 until 8) {
                val sx = if (hf) 7 - x else x
                val sy = if (vf) 7 - y else y
                out[(my * 8 + y) * w + mx * 8 + x] = pal[(pb + f.get(d, 0, sx, sy)) and 0xFF]
            }
        }
        return out
    }
}
