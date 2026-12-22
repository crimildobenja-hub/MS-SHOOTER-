package com.crimildo.jogo

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.SurfaceView
import kotlin.math.*
import kotlin.random.Random

class GameView(context: Context) : SurfaceView(context), Runnable {

    private class Arma(val nome: String, val dano: Float, val espera: Float, val alcance: Float, val tiros: Int = 1)
    private class Soldado(val nome: String, var x: Float, var y: Float, var arma: Int) {
        var vida = 100f; var vivo = true; var recarga = 1f; var salto = 0f
        var agachado = false; var ax = 0f; var ay = 1f; var desvio = 0f
        var dx = 0f; var dy = 0f; var tx = 0f; var ty = 0f
    }
    private class Tiro(val x1: Float, val y1: Float, val x2: Float, val y2: Float, var t: Float = 0.08f)
    private enum class Fase { LOBBY, AVIAO, QUEDA, JOGO, FIM }

    private val armas = listOf(
        Arma("M1887", 16f, 0.9f, 220f, 5), Arma("MP40", 9f, 0.12f, 320f),
        Arma("AK47", 16f, 0.22f, 430f), Arma("M4A1", 14f, 0.18f, 450f),
        Arma("AWM", 85f, 1.6f, 700f), Arma("Desert Eagle", 30f, 0.5f, 380f))
    private val modos = listOf("PÔR DO SOL", "NOITE COM FOGOS", "TEMPESTADE")
    private val locais = listOf(
        Triple("MONTE CENTRAL", 1900f, 1450f), Triple("BAIXA", 2380f, 2730f), Triple("POLANA", 2940f, 1615f),
        Triple("MATOLA", 1055f, 2775f), Triple("AEROPORTO", 950f, 640f), Triple("CATEMBE", 3375f, 3310f),
        Triple("COSTA DO SOL", 930f, 1120f), Triple("TOFO", 1760f, 890f), Triple("MAFALALA", 745f, 1990f))

    private val paredes = ArrayList<RectF>()
    private val carros = ArrayList<RectF>()
    private val casas = ArrayList<RectF>()
    private val todos = ArrayList<Soldado>()
    private val tiros = ArrayList<Tiro>()
    private val avisos = ArrayList<Pair<String, Float>>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fundoId = resources.getIdentifier("lobby", "drawable", context.packageName)
    private val fundo: Bitmap? = if (fundoId != 0) BitmapFactory.decodeResource(resources, fundoId) else null

    // recortes do herói: em pé, de joelhos e versão dos bots (4 cores)
    private val sprites: List<Bitmap> = fundo?.takeIf { it.height > it.width }?.let { f ->
        val e = f.width / 1920f
        fun recorte(i: Int, tom: Float): Bitmap {
            val lw = (320 * e).toInt(); val lh = (640 * e).toInt()
            val cor = IntArray(lw * lh); val mask = IntArray(lw * lh)
            f.getPixels(cor, 0, lw, (i * 640 * e).toInt(), (1440 * e).toInt(), lw, lh)
            f.getPixels(mask, 0, lw, ((i * 640 + 320) * e).toInt(), (1440 * e).toInt(), lw, lh)
            val hsv = FloatArray(3)
            for (n in cor.indices) {
                var c = cor[n]
                if (tom != 0f) {
                    Color.colorToHSV(c, hsv)
                    if (hsv[1] > 0.6f && (hsv[0] < 12f || hsv[0] > 340f)) {
                        hsv[0] = (hsv[0] + tom) % 360f; c = Color.HSVToColor(hsv)
                    }
                }
                val a = Color.red(mask[n])
                cor[n] = (if (a < 20) 0 else a shl 24) or (c and 0xFFFFFF)
            }
            return Bitmap.createBitmap(cor, lw, lh, Bitmap.Config.ARGB_8888)
        }
        listOf(recorte(0, 0f), recorte(1, 0f), recorte(2, 220f), recorte(2, 120f), recorte(2, 285f), recorte(2, 45f))
    } ?: emptyList()

    private fun figura(c: Canvas, x: Float, y: Float, heroi: Boolean, baixo: Boolean, n: Int, passo: Float, olhaDireita: Boolean) {
        if (sprites.isEmpty()) { boneco(c, x, y, heroi, baixo, n, passo); return }
        val img = if (heroi) sprites[if (baixo) 1 else 0] else sprites[2 + n % 4]
        val alt = if (!baixo) 124f else if (heroi) 170f else 96f
        val larg = if (baixo && !heroi) 62f else alt / 2
        c.save(); c.translate(x, y + 30 - abs(passo) * 5)
        if (olhaDireita) c.scale(-1f, 1f)
        c.rotate(passo * 4)
        p.color = Color.WHITE; p.isFilterBitmap = true
        c.drawBitmap(img, null, RectF(-larg / 2, -alt, larg / 2, 0f), p)
        c.restore()
    }

    @Volatile private var ativo = false
    private var linha: Thread? = null
    private var fase = Fase.LOBBY
    private var modo = 0
    private var tempo = 0f
    private var relogio = 0f
    private var zona = 2900f
    private var lugar = 0
    private var u = 1f
    private var w = 1280f
    private var joyId = -1
    private var fogoId = -1
    private var joyX = 0f
    private var joyY = 0f
    private var movX = 0f
    private var movY = 0f
    private lateinit var eu: Soldado

    init {
        for ((_, cx, cy) in locais.drop(1)) {
            for (i in 0..3) casa(cx - 230 + (i % 2) * 280, cy - 200 + (i / 2) * 250)
            carros.add(RectF(cx - 40, cy - 20, cx + 50, cy + 25))
        }
        for (i in 0..11) {
            val x = 1900 + cos(i * 0.52f) * 330
            val y = 1450 + sin(i * 0.52f) * 330
            carros.add(RectF(x - 45, y - 18, x + 45, y + 18))
        }
    }

    // Casas sempre abertas: portas em cima e em baixo
    private fun casa(x: Float, y: Float) {
        casas.add(RectF(x, y, x + 180, y + 150))
        for (yy in listOf(y, y + 138)) {
            paredes.add(RectF(x, yy, x + 55, yy + 12))
            paredes.add(RectF(x + 125, yy, x + 180, yy + 12))
        }
        paredes.add(RectF(x, y, x + 12, y + 150))
        paredes.add(RectF(x + 168, y, x + 180, y + 150))
    }

    fun resume() { ativo = true; linha = Thread(this).also { it.start() } }
    fun pause() { ativo = false; linha?.join() }
    fun onBack(): Boolean = synchronized(todos) {
        if (fase == Fase.LOBBY) false else { fase = Fase.LOBBY; true }
    }

    override fun run() {
        var antes = System.nanoTime()
        while (ativo) {
            val agora = System.nanoTime()
            val dt = min((agora - antes) / 1e9f, 0.05f)
            antes = agora
            if (!holder.surface.isValid) { Thread.sleep(16); continue }
            val c = holder.surface.lockHardwareCanvas() ?: continue
            synchronized(todos) {
                u = height / 720f; w = width / u
                atualizar(dt)
                c.save(); c.scale(u, u); desenhar(c); c.restore()
            }
            holder.surface.unlockCanvasAndPost(c)
            Thread.sleep(8)
        }
    }

    private fun comecar() {
        todos.clear(); tiros.clear(); avisos.clear()
        for (i in 0 until 50) {
            val s = Soldado(if (i == 0) "CRIMILDO" else "BOT$i", 1900f, 1450f, if (i == 0) 3 else Random.nextInt(6))
            val a = Random.nextFloat() * 6.28f
            val r = 60 + Random.nextFloat() * 420
            s.tx = 1900 + cos(a) * r; s.ty = 1450 + sin(a) * r
            todos.add(s)
        }
        eu = todos[0]; eu.tx = 1900f; eu.ty = 1450f
        zona = 2900f; relogio = 0f; movX = 0f; movY = 0f; joyId = -1; fogoId = -1
        fase = Fase.AVIAO
    }

    private fun atualizar(dt: Float) {
        tempo += dt; relogio += dt
        tiros.forEach { it.t -= dt }; tiros.removeAll { it.t <= 0 }
        avisos.removeAll { tempo - it.second > 4 }
        if (fase == Fase.AVIAO && relogio > 3.5f) { fase = Fase.QUEDA; relogio = 0f }
        if (fase == Fase.QUEDA) {
            eu.tx += movX * 250 * dt; eu.ty += movY * 250 * dt
            todos.forEach { it.x = it.tx; it.y = it.ty }
            if (relogio > 4f) { fase = Fase.JOGO; relogio = 0f }
        }
        if (fase != Fase.JOGO || relogio < 0.8f) return   // aterragem de joelhos
        zona = max(150f, zona - 15 * dt)
        for (s in todos) {
            if (!s.vivo) continue
            s.recarga -= dt; s.salto -= dt
            if (hypot(s.x - 1900, s.y - 1450) > zona) ferir(s, 6 * dt, "ZONA")
            if (s === eu) {
                mover(s, movX, movY, if (s.agachado) 90f else 190f, dt)
                if (fogoId != -1) disparar(s, alvo(s, armas[s.arma].alcance))
            } else bot(s, dt)
            if (fase != Fase.JOGO) return
        }
    }

    private fun bot(s: Soldado, dt: Float) {
        val perto = alvo(s, armas[s.arma].alcance)
        if (perto != null) disparar(s, perto)
        s.desvio -= dt
        if (s.desvio <= 0) {
            s.desvio = 0.4f + Random.nextFloat()
            val rival = perto ?: todos.filter { it.vivo && it !== s }.minByOrNull { hypot(it.x - s.x, it.y - s.y) } ?: return
            var a = atan2(rival.y - s.y, rival.x - s.x)
            if (perto != null) a += if (Random.nextBoolean()) 1.6f else -1.6f
            if (hypot(s.x - 1900, s.y - 1450) > zona - 80) a = atan2(1450 - s.y, 1900 - s.x)
            s.dx = cos(a); s.dy = sin(a)
            s.agachado = perto != null && Random.nextInt(5) == 0
            if (Random.nextInt(4) == 0) s.salto = 0.6f
        }
        if (!mover(s, s.dx, s.dy, if (s.agachado) 70f else 130f, dt)) {
            val a = Random.nextFloat() * 6.28f
            s.dx = cos(a); s.dy = sin(a); s.desvio = 0.7f
        }
    }

    private fun livre(x: Float, y: Float, saltando: Boolean) =
        paredes.none { it.contains(x, y) } && (saltando || carros.none { it.contains(x, y) })

    private fun mover(s: Soldado, dx: Float, dy: Float, vel: Float, dt: Float): Boolean {
        if (dx == 0f && dy == 0f) return true
        s.ax = dx; s.ay = dy
        val nx = (s.x + dx * vel * dt).coerceIn(150f, 3850f)
        val ny = (s.y + dy * vel * dt).coerceIn(150f, 3850f)
        var andou = false
        if (livre(nx, s.y, s.salto > 0)) { s.x = nx; andou = true }
        if (livre(s.x, ny, s.salto > 0)) { s.y = ny; andou = true }
        return andou
    }

    private fun visivel(a: Soldado, b: Soldado): Boolean {
        val n = (hypot(b.x - a.x, b.y - a.y) / 12).toInt()
        for (i in 1 until n) {
            val x = a.x + (b.x - a.x) * i / n
            val y = a.y + (b.y - a.y) * i / n
            if (paredes.any { it.contains(x, y) }) return false
            if (b.agachado && carros.any { it.contains(x, y) }) return false
        }
        return true
    }

    private fun alvo(s: Soldado, alcance: Float) = todos
        .filter { it.vivo && it !== s && hypot(it.x - s.x, it.y - s.y) < alcance }
        .sortedBy { hypot(it.x - s.x, it.y - s.y) }
        .firstOrNull { visivel(s, it) }

    private fun disparar(s: Soldado, r: Soldado?) {
        val a = armas[s.arma]
        if (s.recarga > 0 || r == null) return
        s.recarga = a.espera
        val d = hypot(r.x - s.x, r.y - s.y)
        s.ax = (r.x - s.x) / max(d, 1f); s.ay = (r.y - s.y) / max(d, 1f)
        for (i in 1..a.tiros) {
            val acerta = Random.nextFloat() < if (s === eu) 0.85f else 0.35f
            val erro = if (acerta) 6f else 50f
            tiros.add(Tiro(s.x, s.y, r.x + (Random.nextFloat() - .5f) * erro, r.y + (Random.nextFloat() - .5f) * erro))
            if (acerta && r.vivo) ferir(r, if (r === eu) a.dano * 0.5f else a.dano, s.nome)
        }
    }

    private fun ferir(s: Soldado, dano: Float, autor: String) {
        s.vida -= dano
        if (s.vida > 0 || !s.vivo) return
        s.vivo = false
        avisos.add("$autor matou ${s.nome}" to tempo)
        if (avisos.size > 5) avisos.removeAt(0)
        val vivos = todos.count { it.vivo }
        if (s === eu || vivos == 1) {
            lugar = if (s === eu) vivos + 1 else 1
            fase = Fase.FIM; fogoId = -1
        }
    }

    private fun ret(c: Canvas, l: Float, t: Float, r: Float, b: Float, cor: Int) {
        p.color = cor; c.drawRect(l, t, r, b, p)
    }
    private fun bola(c: Canvas, x: Float, y: Float, r: Float, cor: Int) {
        p.color = cor; c.drawCircle(x, y, r, p)
    }
    private fun texto(c: Canvas, t: String, x: Float, y: Float, tam: Float, cor: Int = Color.WHITE) {
        p.color = cor; p.textSize = tam; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD; c.drawText(t, x, y, p)
    }

    private fun oval(c: Canvas, l: Float, t: Float, r: Float, b: Float, cor: Int) {
        p.color = cor; c.drawOval(l, t, r, b, p)
    }
    private fun caixa(c: Canvas, l: Float, t: Float, r: Float, b: Float, raio: Float, cor: Int) {
        p.color = cor; c.drawRoundRect(l, t, r, b, raio, raio, p)
    }
    private fun forma(c: Canvas, cor: Int, vararg v: Float) {
        val f = Path(); f.moveTo(v[0], v[1])
        for (i in 2 until v.size step 2) f.lineTo(v[i], v[i + 1])
        f.close(); p.color = cor; c.drawPath(f, p)
    }

    private fun boneco(c: Canvas, x: Float, y: Float, heroi: Boolean, baixo: Boolean, n: Int, passo: Float) {
        val roupas = intArrayOf(0xFF2E6FD8.toInt(), 0xFF8E44AD.toInt(), 0xFF1E9E75.toInt(), 0xFFE67E22.toInt(), 0xFF5D6D7E.toInt())
        val cabelos = intArrayOf(0xFFECEFF1.toInt(), 0xFF6D3B1F.toInt(), 0xFFE84393.toInt(), 0xFF22252A.toInt(), 0xFFF4C542.toInt())
        val roupa = if (heroi) 0xFF1B1B20.toInt() else roupas[n % 5]
        val cabelo = if (heroi) 0xFF121014.toInt() else cabelos[(n / 5) % 5]
        val linha = 0xFF0A0A0C.toInt()
        val vermelho = 0xFFD62839.toInt()
        c.save(); c.translate(x, y); if (baixo) c.scale(1f, 0.78f)
        for (lado in listOf(-1f, 1f)) {
            val h = passo * lado * 4
            caixa(c, lado * 7 - 5, 8f, lado * 7 + 5, 26f + h, 4f, linha)
            caixa(c, lado * 7 - 7, 22f + h, lado * 7 + 7, 29f + h, 3f, if (heroi) vermelho else Color.WHITE)
        }
        caixa(c, -16f, -12f, 16f, 14f, 8f, linha)
        caixa(c, -14f, -10f, 14f, 12f, 7f, roupa)
        forma(c, Color.WHITE, -6f, -10f, 6f, -10f, 0f, 6f)
        if (heroi) { ret(c, -13f, -8f, -9f, 12f, vermelho); ret(c, 9f, -8f, 13f, 12f, vermelho) }
        bola(c, 0f, -24f, 16f, linha); bola(c, 0f, -24f, 14.5f, 0xFFD39A72.toInt())
        for (lado in listOf(-1f, 1f)) {
            oval(c, lado * 6 - 4, -26f, lado * 6 + 4, -18f, Color.WHITE)
            bola(c, lado * 6, -22f, 2.6f, if (heroi) linha else roupa)
            bola(c, lado * 6 - 1, -23f, 0.9f, Color.WHITE)
        }
        forma(c, cabelo, -17f, -22f, -25f, -36f, -14f, -37f, -17f, -50f, -5f, -43f, 1f, -56f,
            7f, -43f, 19f, -49f, 15f, -36f, 25f, -34f, 17f, -22f, 10f, -31f, 5f, -26f, -1f, -33f, -8f, -27f, -11f, -32f)
        if (heroi) {   // dragãozinho branco no ombro
            forma(c, 0xFFE8DCD5.toInt(), 20f, -10f, 40f, -30f, 34f, -8f)
            oval(c, 11f, -14f, 29f, 5f, Color.WHITE)
            bola(c, 20f, -20f, 9f, Color.WHITE)
            forma(c, 0xFFD9C7A8.toInt(), 17f, -27f, 15f, -38f, 22f, -28f)
            forma(c, 0xFFD9C7A8.toInt(), 23f, -27f, 30f, -36f, 28f, -23f)
            bola(c, 18f, -21f, 2.6f, 0xFF29A8E0.toInt()); bola(c, 24f, -21f, 2.6f, 0xFF29A8E0.toInt())
        }
        c.restore()
    }

    private val chao: Bitmap? = fundo?.takeIf { it.height >= it.width * 2 }?.let { f ->
        val e = f.width / 1920f
        Bitmap.createBitmap(f, 0, (2080 * e).toInt(), (1920 * e).toInt(), (1920 * e).toInt())
    }

    private fun desenhar(c: Canvas) {
        if (fase == Fase.LOBBY) { lobby(c); return }
        if (fase == Fase.AVIAO && fundo != null) { arte(c, 1); hud(c); return }
        val camX = if (fase == Fase.AVIAO) 1900f else eu.x
        val camY = if (fase == Fase.AVIAO) 1450f else eu.y
        val z = 1.05f
        c.drawColor(0xFF14679A.toInt())
        c.save(); c.translate(w / 2, 360f); c.scale(z, z); c.translate(-camX, -camY)
        fun perto(x: Float, y: Float) = abs(x - camX) < w / 2 + 120 && abs(y - camY) < 420
        p.color = Color.WHITE; p.isFilterBitmap = true
        chao?.let { c.drawBitmap(it, null, RectF(0f, 0f, 4000f, 4000f), p) }
        casas.forEach {
            ret(c, it.left, it.top, it.right, it.bottom, 0xFFC99E6E.toInt())
            for (i in 1..5) ret(c, it.left, it.top + i * 25, it.right, it.top + i * 25 + 2, 0xFFAD8256.toInt())
        }
        paredes.forEach {
            ret(c, it.left, it.top, it.right, it.bottom, 0xFF5A3A2A.toInt())
            ret(c, it.left + 2, it.top + 2, it.right - 2, it.top + 5, 0xFFD8B48A.toInt())
        }
        carros.forEach {
            oval(c, it.left, it.bottom - 8, it.right + 12, it.bottom + 12, 0x55000000)
            caixa(c, it.left, it.top, it.right, it.bottom, 14f, 0xFFC0392B.toInt())
            caixa(c, it.left + 22, it.top + 6, it.right - 22, it.bottom - 6, 6f, 0xFF9FD8EF.toInt())
            bola(c, it.left + 18, it.bottom, 9f, Color.BLACK); bola(c, it.right - 18, it.bottom, 9f, Color.BLACK)
        }
        ret(c, 0f, 0f, 4000f, 4000f, intArrayOf(0x2EFF8C00, 0x7805052D, 0x660A192D)[modo])
        if (modo > 0) casas.forEach { ret(c, it.left + 25, it.top + 40, it.left + 50, it.top + 65, 0xFFFFD750.toInt()) }
        locais.forEach { texto(c, it.first, it.second, it.third - 230, 30f) }
        if (fase != Fase.AVIAO) todos.forEachIndexed { n, s ->
            if (!s.vivo || !perto(s.x, s.y)) return@forEachIndexed
            val ajoelhado = fase == Fase.JOGO && relogio < 0.8f
            val alto = if (fase == Fase.QUEDA) (4 - relogio) * 60 else if (s.salto > 0) sin(s.salto / 0.6f * 3.14f) * 25 else 0f
            val anda = if (s === eu) movX != 0f || movY != 0f else true
            oval(c, s.x - 18, s.y + 22, s.x + 18, s.y + 34, 0x55000000)
            if (ajoelhado) for (i in 0..5) bola(c, s.x - 30 + i * 12, s.y + 28, 6 + relogio * 14, 0x66D2BE96)
            figura(c, s.x, s.y - alto, s === eu, s.agachado || ajoelhado, n, if (anda) sin(tempo * 12 + n) else 0f, s.ax > 0)
            if (fase == Fase.QUEDA) {
                p.color = if (s === eu) 0xFFD62839.toInt() else 0xFF333845.toInt()
                c.drawArc(s.x - 45, s.y - alto - 155, s.x + 45, s.y - alto - 95, 180f, 180f, true, p)
            } else {
                caixa(c, s.x - 22, s.y - 108, s.x + 22, s.y - 101, 3f, 0xAA000000.toInt())
                caixa(c, s.x - 21, s.y - 107, s.x - 21 + s.vida * 0.42f, s.y - 102, 2f, if (s === eu) 0xFF4CE05A.toInt() else 0xFFFF4B55.toInt())
            }
        }
        p.strokeWidth = 4f
        tiros.forEach {
            p.color = 0xFFFFE066.toInt(); c.drawLine(it.x1, it.y1, it.x2, it.y2, p)
            bola(c, it.x2, it.y2, 6f, 0xFFFF9F1C.toInt())
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 12f
        bola(c, 1900f, 1450f, zona, 0xCC508CFF.toInt())
        p.style = Paint.Style.FILL
        c.restore()
        ceu(c)
        hud(c)
    }

    private fun ceu(c: Canvas) {
        if (modo == 0) bola(c, w / 2 + 220, 100f, 55f, Color.argb(170, 255, 170, 50))
        if (modo == 1) {
            bola(c, w - 180, 130f, 40f, Color.rgb(245, 245, 220))
            val cores = listOf(Color.RED, Color.YELLOW, Color.BLUE, Color.MAGENTA)
            for (f in 0..3) {
                val t = (tempo * 0.7f + f * 0.27f) % 1f
                for (i in 0..15) bola(c, w * (0.15f + f * 0.23f) + cos(i * 0.39f) * t * 90,
                    150 + sin(i * 0.39f) * t * 90, 4 * (1 - t), cores[f])
            }
        }
        if (modo == 2) {
            p.strokeWidth = 2f; p.color = Color.argb(140, 200, 220, 255)
            repeat(90) {
                val x = Random.nextFloat() * w; val y = Random.nextFloat() * 720
                c.drawLine(x, y, x - 8, y + 28, p)
            }
            if (tempo % 5f < 0.12f) ret(c, 0f, 0f, w, 720f, Color.argb(150, 255, 255, 255))
        }
    }

    private fun hud(c: Canvas) {
        texto(c, "${todos.count { it.vivo }}/50 VIVOS", w - 130, 40f, 30f)
        avisos.forEachIndexed { i, a -> texto(c, a.first, 190f, 40f + i * 28, 22f) }
        if (fase == Fase.AVIAO) {
            val x = relogio / 3.5f * w
            if (fundo == null) ret(c, x - 90, 200f, x + 90, 240f, Color.LTGRAY)
            ret(c, 0f, 325f, w, 380f, 0x99000000.toInt())
            texto(c, "AVIÃO CG-07 • ${modos[modo]}", w / 2, 360f, 40f)
        }
        if (fase == Fase.JOGO) {
            bola(c, 170f, 560f, 90f, Color.argb(60, 255, 255, 255))
            bola(c, 170 + movX * 60, 560 + movY * 60, 35f, Color.argb(150, 255, 255, 255))
            botao(c, w - 130, 560f, "FOGO"); botao(c, w - 280, 620f, "SALTAR")
            botao(c, w - 280, 480f, "BAIXAR"); botao(c, w - 130, 400f, "ARMA")
            barraEMapa(c)
        }
        if (fase == Fase.FIM) {
            ret(c, 0f, 0f, w, 720f, Color.argb(170, 0, 0, 0))
            texto(c, if (lugar == 1) "VITÓRIA!" else "FICASTE EM #$lugar", w / 2, 370f,
                if (lugar == 1) 150f else 80f, Color.YELLOW)
            texto(c, "Toca para voltar ao lobby", w / 2, 500f, 30f)
        }
    }

    private fun botao(c: Canvas, x: Float, y: Float, t: String) {
        bola(c, x, y, 64f, 0xCCFFFFFF.toInt()); bola(c, x, y, 60f, 0xD916121C.toInt())
        texto(c, t, x, y + 8, 22f)
    }

    private fun barraEMapa(c: Canvas) {
        caixa(c, w / 2 - 190, 650f, w / 2 + 190, 708f, 14f, 0xCC101014.toInt())
        texto(c, armas[eu.arma].nome, w / 2, 678f, 24f)
        ret(c, w / 2 - 170, 688f, w / 2 - 170 + eu.vida.coerceAtLeast(0f) * 3.4f, 700f, 0xFF4CE05A.toInt())
        val mx = w - 190
        val my = 70f
        p.color = Color.WHITE
        ret(c, mx - 3, my - 3, mx + 163, my + 163, Color.WHITE)
        chao?.let { c.drawBitmap(it, null, RectF(mx, my, mx + 160, my + 160), p) }
        c.save(); c.clipRect(mx, my, mx + 160, my + 160)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f
        bola(c, mx + 1900 * 0.04f, my + 1450 * 0.04f, zona * 0.04f, Color.WHITE)
        p.style = Paint.Style.FILL
        bola(c, mx + eu.x * 0.04f, my + eu.y * 0.04f, 5f, Color.YELLOW)
        c.restore()
    }

    private fun arte(c: Canvas, n: Int) {
        val f = fundo ?: return
        val meia = f.width * 720 / 1920
        val arteW = f.width * 1280 / 1920
        val larg = min(arteW.toFloat(), meia * w / 720)
        val x = ((arteW - larg) / 2).toInt()
        c.drawBitmap(f, Rect(x, n * meia, x + larg.toInt(), (n + 1) * meia), RectF(0f, 0f, w, 720f), p)
    }

    private fun lobby(c: Canvas) {
        c.drawColor(0xFF23103A.toInt())
        val f = fundo
        if (f != null) {
            p.color = Color.WHITE; p.isFilterBitmap = true
            c.drawBitmap(f, Rect(0, 0, f.width * 1280 / 1920, f.width * 720 / 1920), RectF(0f, 0f, w, 720f), p)
        } else {
            caixa(c, w * 0.64f, 180f, w * 0.83f, 264f, 16f, 0xFFFFCD00.toInt())
            texto(c, "START", w * 0.735f, 240f, 50f, Color.BLACK)
        }
        caixa(c, w * 0.64f, 267f, w * 0.83f, 320f, 8f, 0xFFFFC21A.toInt())
        texto(c, modos[modo], w * 0.735f, 291f, 21f, Color.BLACK)
        texto(c, "toca para mudar • 50 jogadores", w * 0.735f, 312f, 14f, Color.BLACK)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean = synchronized(todos) {
        val i = e.actionIndex
        val id = e.getPointerId(i)
        val x = e.getX(i) / u
        val y = e.getY(i) / u
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (fase == Fase.LOBBY) {
                    if (x > w * 0.63f && x < w * 0.84f) {
                        if (y > 175 && y < 265) comecar()
                        else if (y >= 265 && y < 335) modo = (modo + 1) % 3
                    }
                } else if (fase == Fase.FIM) fase = Fase.LOBBY
                else if (x < w / 2) { joyId = id; joyX = x; joyY = y }
                else if (hypot(x - (w - 130), y - 560) < 75) fogoId = id
                else if (hypot(x - (w - 280), y - 620) < 70) { if (eu.salto <= 0) eu.salto = 0.6f }
                else if (hypot(x - (w - 280), y - 480) < 70) eu.agachado = !eu.agachado
                else if (hypot(x - (w - 130), y - 400) < 70) eu.arma = (eu.arma + 1) % armas.size
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) {
                if (e.getPointerId(k) != joyId) continue
                val dx = e.getX(k) / u - joyX
                val dy = e.getY(k) / u - joyY
                val d = max(hypot(dx, dy), 60f)
                movX = dx / d; movY = dy / d
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (id == joyId) { joyId = -1; movX = 0f; movY = 0f }
                if (id == fogoId) fogoId = -1
            }
        }
        true
    }
}
