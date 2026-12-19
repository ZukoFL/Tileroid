package ua.tileroid.core

/** Файл усередині ROM (NDS-файлова система або архів NARC). */
class RomFile(val id: Int, val path: String, val start: Int, val size: Int) {
    val ext: String get() = path.substringAfterLast('.', "").lowercase()
}

/** Що за дані лежать за зміщенням (графіка, палітра, архів...). */
sealed class Nitro {
    class Graphics(val dataOff: Int, val dataSize: Int, val bpp: Int, val widthTiles: Int) : Nitro()
    class Palette(val dataOff: Int, val count: Int) : Nitro()
    class Screen(val dataOff: Int, val widthPx: Int, val heightPx: Int) : Nitro()
    class Archive(val files: List<RomFile>) : Nitro()
    class Compressed(val type: CompType) : Nitro()
    object Unknown : Nitro()
}

object Nds {
    fun isNds(b: Buf): Boolean {
        if (b.size < 0x200) return false
        val fnt = b.u32(0x40); val fat = b.u32(0x48); val romSize = b.u32(0x80)
        return fnt in 0x200L until b.size.toLong() && fat in 0x200L until b.size.toLong() && romSize in 0x200..(b.size.toLong() + 0x1000)
    }

    /** Список усіх файлів NDS-ROM з шляхами. */
    fun files(b: Buf): List<RomFile> {
        val fnt = b.u32(0x40).toInt(); val fat = b.u32(0x48).toInt(); val fatSize = b.u32(0x4C).toInt()
        val total = fatSize / 8
        val res = ArrayList<RomFile>()
        val seen = HashSet<Int>()
        fun walk(dirId: Int, path: String, depth: Int) {
            if (depth > 32) return
            val e = fnt + (dirId and 0xFFF) * 8
            if (e + 8 > b.size) return
            var p = fnt + b.u32(e).toInt()
            var fid = b.u16(e + 4)
            while (p in 0 until b.size) {
                val len = b[p++]
                if (len == 0) break
                val nl = len and 0x7F
                val name = String(b.read(p, nl), Charsets.ISO_8859_1)
                p += nl
                if (len and 0x80 != 0) {
                    val sub = b.u16(p); p += 2
                    walk(sub, "$path$name/", depth + 1)
                } else {
                    if (fid < total) {
                        val s = b.u32(fat + fid * 8).toInt(); val en = b.u32(fat + fid * 8 + 4).toInt()
                        res.add(RomFile(fid, path + name, s, en - s)); seen.add(fid)
                    }
                    fid++
                }
            }
        }
        walk(0xF000, "", 0)
        for (i in 0 until total) if (i !in seen) {
            val s = b.u32(fat + i * 8).toInt(); val en = b.u32(fat + i * 8 + 4).toInt()
            if (en > s) res.add(RomFile(i, "overlay/overlay_%04d.bin".format(i), s, en - s))
        }
        return res
    }

    private fun magic(b: Buf, o: Int): String = if (o + 4 <= b.size) String(b.read(o, 4), Charsets.ISO_8859_1) else ""

    /** Шукає блок (чанк) усередині Nitro-файлу. */
    private fun chunk(b: Buf, start: Int, name: String): Int {
        val hdr = b.u16(start + 0x0C)
        val count = b.u16(start + 0x0E)
        var p = start + hdr
        repeat(count.coerceAtMost(32)) {
            if (p + 8 > b.size) return -1
            if (magic(b, p) == name) return p
            val sz = b.u32(p + 4).toInt()
            if (sz <= 0) return -1
            p += sz
        }
        return -1
    }

    fun narcFiles(b: Buf, start: Int): List<RomFile> {
        val fatb = chunk(b, start, "BTAF"); val gmif = chunk(b, start, "GMIF")
        if (fatb < 0 || gmif < 0) return emptyList()
        val n = b.u16(fatb + 8)
        val data = gmif + 8
        return (0 until n).map { i ->
            val s = b.u32(fatb + 12 + i * 8).toInt(); val e = b.u32(fatb + 16 + i * 8).toInt()
            RomFile(i, "%04d".format(i), data + s, e - s)
        }
    }

    /** Визначає, що лежить за зміщенням: графіка NCGR, палітра NCLR, мапа NSCR, архів NARC, стиснення. */
    fun identify(b: Buf, off: Int): Nitro {
        try {
            when (magic(b, off)) {
                "RGCN" -> {
                    val c = chunk(b, off, "RAHC")
                    if (c >= 0) {
                        val bpp = if (b.u32(c + 0x0C) == 4L) 8 else 4
                        val w = b.u16(c + 0x0A).let { if (it == 0xFFFF) 0 else it }
                        return Nitro.Graphics(c + 0x20, b.u32(c + 0x18).toInt(), bpp, w)
                    }
                }
                "RLCN" -> {
                    val c = chunk(b, off, "TTLP")
                    if (c >= 0) {
                        val sz = b.u32(c + 0x10).toInt()
                        return Nitro.Palette(c + 0x18, (sz / 2).coerceIn(1, 256))
                    }
                }
                "RCSN" -> {
                    val c = chunk(b, off, "NRCS")
                    if (c >= 0) return Nitro.Screen(c + 0x14, b.u16(c + 8), b.u16(c + 0x0A))
                }
                "NARC" -> return Nitro.Archive(narcFiles(b, off))
            }
            val t = CompType.byId(b[off])
            if (t != null) {
                val r = Compression.decompress(b, off)
                if (r.data.isNotEmpty()) return Nitro.Compressed(t)
            }
        } catch (_: Exception) {}
        return Nitro.Unknown
    }
}

/** Відомості про ROM і найкращий формат тайлів за замовчуванням. */
class RomInfo(val system: String, val title: String, val formatId: String, val ptrMode: PtrMode) {
    companion object {
        fun detect(b: Buf, name: String): RomInfo {
            val ext = name.substringAfterLast('.', "").lowercase()
            fun ascii(o: Int, n: Int) = String(b.read(o, n), Charsets.ISO_8859_1).trim { it <= ' ' || it.code > 126 }
            if (b.size >= 4 && b[0] == 0x4E && b[1] == 0x45 && b[2] == 0x53 && b[3] == 0x1A)
                return RomInfo("NES / Famicom", name.substringBeforeLast('.'), "2nes", PtrMode.NES8000)
            if (ext == "nds" || ext == "dsi" || (Nds.isNds(b) && ext !in listOf("gba", "agb")))
                return RomInfo("Nintendo DS", ascii(0, 12) + " (" + ascii(0x0C, 4) + ")", "4gba", PtrMode.RAW32)
            if (b.size > 0xC0 && b[0xB2] == 0x96)
                return RomInfo("Game Boy Advance", ascii(0xA0, 12) + " (" + ascii(0xAC, 4) + ")", "4gba", PtrMode.GBA)
            if (b.size > 0x150 && b[0x104] == 0xCE && b[0x105] == 0xED)
                return RomInfo(if (b[0x143] and 0x80 != 0) "Game Boy Color" else "Game Boy", ascii(0x134, 15), "2gb", PtrMode.RAW32)
            if (b.size > 0x200 && ascii(0x100, 4) == "SEGA")
                return RomInfo("Sega Genesis / Mega Drive", ascii(0x150, 48), "4md", PtrMode.RAW32)
            if (ext in listOf("sms", "gg")) return RomInfo("Sega Master System / GG", name, "4sms", PtrMode.RAW32)
            if (ext in listOf("sfc", "smc", "fig", "swc")) {
                val h = if (b.size % 1024 == 512) 512 else 0
                val lo = ascii(h + 0x7FC0, 21); val hi = ascii(h + 0xFFC0, 21)
                val isHi = b.size > h + 0x10000 && hi.count { it.isLetterOrDigit() } > lo.count { it.isLetterOrDigit() }
                return RomInfo("Super Nintendo", if (isHi) hi else lo, "4snes", if (isHi) PtrMode.SNESHI else PtrMode.SNESLO)
            }
            if (ext in listOf("pce")) return RomInfo("PC Engine", name, "4snes", PtrMode.RAW32)
            if (ext in listOf("ngp", "ngc")) return RomInfo("Neo Geo Pocket", ascii(0x24, 12), "2ngp", PtrMode.RAW32)
            return RomInfo("Невідомо", name, "4gba", PtrMode.RAW32)
        }
    }
}
