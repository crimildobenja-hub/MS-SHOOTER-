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
        val alt = if (!baixo) (if (heroi) 150f else 112f) else if (heroi) 190f else 86f
        val larg = if (baixo && !heroi) 56f else alt / 2
        c.save(); c.translate(x, y + 30 - abs(passo) * 5)
        if (olhaDireita) c.scale(-1f, 1f)
        c.rotate(passo * 4)
        p.color = Color.WHITE; p.isFilterBitmap = true
        p.colorFilter = LightingColorFilter(0xFFFFFF, if (heroi) 0x222222 else 0x303030)
        c.drawBitmap(img, null, RectF(-larg / 2, -alt, larg / 2, 0f), p)
        p.colorFilter = null
        c.restore()
    }

    private val costas: Bitmap? = fundo?.takeIf { it.height >= it.width * 2 }?.let { f ->
        val e = f.width / 1920f; val l = (640 * e).toInt()
        val cor = IntArray(l * l); val mask = IntArray(l * l)
        f.getPixels(cor, 0, l, (1280 * e).toInt(), 0, l, l)
        f.getPixels(mask, 0, l, (1280 * e).toInt(), l, l, l)
        for (i in cor.indices) { val a = Color.red(mask[i]); cor[i] = (if (a < 40) 0 else a shl 24) or (cor[i] and 0xFFFFFF) }
        Bitmap.createBitmap(cor, l, l, Bitmap.Config.ARGB_8888)
    }
    private val pente = intArrayOf(2, 32, 30, 30, 5, 7)
    private val slots = intArrayOf(3, 1)
    private val balas = intArrayOf(30, 30)
    private val chaoArmas = ArrayList<Triple<Float, Float, Int>>()
    private var sel = 0
    private var yaw = -1.57f
    private var olharId = -1
    private var olharX = 0f
    private var mira = false
    private var correr = false
    private var colete = 100f
    private var cura = 0f
    private var recarga = 0f
    private var clarao = 0f
    private var mirado: Soldado? = null
    private var camX = 0f
    private var camY = 0f
    private var camZ = 115f
    private var foco = 600f
    private val som = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 60)

    private fun jogador(dt: Float) {
        val fx = cos(yaw); val fy = sin(yaw)
        eu.arma = slots[sel]
        mover(eu, -fx * movY - fy * movX, -fy * movY + fx * movX, if (eu.agachado) 90f else if (correr) 290f else 180f, dt)
        eu.ax = fx; eu.ay = fy
        cura -= dt
        if (recarga > 0) { recarga -= dt; if (recarga <= 0) balas[sel] = pente[slots[sel]] }
        if (fogoId != -1 && recarga <= 0 && eu.recarga <= 0) {
            if (balas[sel] <= 0) recarga = 1.5f
            else {
                balas[sel]--; clarao = 0.07f
                som.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 40)
                val r = mirado
                if (r != null) disparar(eu, r) else eu.recarga = armas[eu.arma].espera
            }
        }
    }

    // projeção 3D: devolve a distância à câmara
    private fun proj(x: Float, y: Float, z: Float, o: FloatArray, i: Int): Float {
        val dx = x - camX; val dy = y - camY
        val d = dx * cos(yaw) + dy * sin(yaw)
        val lado = -dx * sin(yaw) + dy * cos(yaw)
        o[i] = w / 2 + lado * foco / max(d, 1f)
        o[i + 1] = 280 + (camZ - z) * foco / max(d, 1f)
        return d
    }

    private fun face(lista: MutableList<Pair<Float, () -> Unit>>, c: Canvas, cor: Int, vararg v: Float) {
        val o = FloatArray(8); var soma = 0f
        for (i in 0..3) {
            val d = proj(v[i * 3], v[i * 3 + 1], v[i * 3 + 2], o, i * 2)
            if (d < 15) return
            soma += d
        }
        lista.add(soma / 4 to { forma(c, cor, *o) })
    }

    private fun bloco(lista: MutableList<Pair<Float, () -> Unit>>, c: Canvas, r: RectF, alt: Float, cor: Int, escura: Int) {
        if (abs(r.centerX() - camX) > 1300 || abs(r.centerY() - camY) > 1300) return
        val l = r.left; val t = r.top; val d = r.right; val b = r.bottom
        face(lista, c, cor, l, t, 0f, d, t, 0f, d, t, alt, l, t, alt)
        face(lista, c, cor, l, b, 0f, d, b, 0f, d, b, alt, l, b, alt)
        face(lista, c, escura, l, t, 0f, l, b, 0f, l, b, alt, l, t, alt)
        face(lista, c, escura, d, t, 0f, d, b, 0f, d, b, alt, d, t, alt)
        face(lista, c, 0xFFD9B98F.toInt(), l, t, alt, d, t, alt, d, b, alt, l, b, alt)
        if (modo > 0 && d - l > 50) face(lista, c, 0xFFFFD750.toInt(), l + 18, b + 1, 35f, l + 36, b + 1, 35f, l + 36, b + 1, 60f, l + 18, b + 1, 60f)
    }

    // cada arma tem forma e cor próprias; origem no punho, cano para a direita
    private fun arma(c: Canvas, n: Int, x: Float, y: Float, k: Float, ang: Float) {
        c.save(); c.translate(x, y); c.rotate(ang); c.scale(k, k)
        val preto = 0xFF1B1D22.toInt(); val metal = 0xFF5B616C.toInt(); val madeira = 0xFF8A4B23.toInt()
        when (n) {
            0 -> { forma(c, madeira, -80f, -4f, -20f, -10f, -20f, 8f, -80f, 24f)
                caixa(c, -24f, -12f, 30f, 8f, 3f, metal); ret(c, 30f, -12f, 120f, -5f, 0xFFB9C0C9.toInt()); ret(c, 30f, -3f, 100f, 3f, metal)
                caixa(c, 34f, -2f, 70f, 9f, 4f, madeira); p.style = Paint.Style.STROKE; p.strokeWidth = 5f; oval(c, -14f, 6f, 16f, 28f, metal); p.style = Paint.Style.FILL }
            1 -> { forma(c, metal, -70f, -8f, -30f, -10f, -30f, -4f, -64f, 14f, -70f, 14f)
                caixa(c, -30f, -11f, 40f, 8f, 4f, metal); ret(c, 40f, -6f, 90f, 1f, preto); ret(c, 14f, 8f, 26f, 62f, preto); forma(c, preto, -10f, 6f, 6f, 6f, 0f, 34f, -16f, 34f) }
            2 -> { forma(c, madeira, -90f, -2f, -28f, -10f, -28f, 8f, -90f, 26f)
                caixa(c, -30f, -12f, 34f, 9f, 2f, preto); caixa(c, 34f, -11f, 80f, 5f, 5f, madeira); ret(c, 80f, -8f, 122f, -2f, metal); ret(c, 110f, -18f, 115f, -8f, metal)
                forma(c, 0xFFB0602A.toInt(), 6f, 8f, 26f, 8f, 48f, 50f, 30f, 56f); forma(c, madeira, -20f, 8f, -6f, 8f, -16f, 34f, -30f, 32f) }
            3 -> { forma(c, preto, -82f, -10f, -30f, -8f, -30f, 4f, -60f, 8f, -82f, 22f)
                caixa(c, -30f, -12f, 30f, 8f, 3f, preto); caixa(c, 30f, -10f, 78f, 6f, 3f, metal); ret(c, 78f, -6f, 112f, -1f, preto)
                caixa(c, -16f, -24f, 22f, -14f, 3f, metal); ret(c, 90f, -18f, 95f, -6f, preto); forma(c, metal, 4f, 8f, 20f, 8f, 32f, 44f, 16f, 46f); forma(c, preto, -22f, 8f, -8f, 8f, -18f, 32f, -32f, 30f) }
            4 -> { val verde = 0xFF3E5B37.toInt()
                forma(c, verde, -95f, -8f, -30f, -10f, 40f, -6f, 40f, 8f, -20f, 8f, -50f, 30f, -95f, 30f); ret(c, 40f, -5f, 165f, 1f, preto); caixa(c, 160f, -8f, 176f, 4f, 2f, preto)
                caixa(c, -34f, -32f, 44f, -18f, 7f, preto); bola(c, 44f, -25f, 7f, 0xFF4FB6E8.toInt()); ret(c, -10f, -18f, 0f, -8f, preto); ret(c, 4f, 8f, 20f, 26f, preto) }
            else -> { forma(c, 0xFFC9CED6.toInt(), -20f, -20f, 62f, -20f, 66f, -2f, -20f, -2f); ret(c, -14f, -2f, 40f, 8f, metal)
                forma(c, preto, -20f, 6f, 6f, 6f, -4f, 46f, -30f, 44f); ret(c, 50f, -25f, 56f, -20f, preto) }
        }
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
            val r = 140 + Random.nextFloat() * 800
            s.tx = 1900 + cos(a) * r; s.ty = 1450 + sin(a) * r
            todos.add(s)
        }
        eu = todos[0]; eu.tx = 1900f; eu.ty = 1450f
        eu.vida = 200f; colete = 100f; yaw = -1.57f; mira = false; correr = false; cura = 0f; recarga = 0f; sel = 0
        slots[0] = 3; slots[1] = 1; balas[0] = 30; balas[1] = 30
        chaoArmas.clear()
        for (i in 0 until 70) { val l = locais[i % locais.size]; chaoArmas.add(Triple(l.second + Random.nextFloat() * 500 - 250, l.third + Random.nextFloat() * 500 - 250, i % 6)) }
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
                jogador(dt)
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
        var d = dano
        if (fase == Fase.JOGO && s === eu) { val c = min(colete, d * 0.6f); colete -= c; d -= c }
        s.vida -= d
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
        foco = if (mira) if (eu.arma == 4) 1500f else 900f else 600f
        camZ = 115f + if (fase == Fase.QUEDA) (4 - relogio) * 90 else 0f
        camX = eu.x - cos(yaw) * 140 - sin(yaw) * 22
        camY = eu.y - sin(yaw) * 140 + cos(yaw) * 22
        val ceuCor = intArrayOf(0xFFF59A55.toInt(), 0xFF0B0D2E.toInt(), 0xFF2B3542.toInt())[modo]
        c.drawColor(ceuCor)
        chao?.let { img ->
            val k = img.width / 4000f
            val src = FloatArray(8); val dst = FloatArray(8)
            val cantos = floatArrayOf(90f, -1f, 90f, 1f, 2800f, 1f, 2800f, -1f)
            for (i in 0..3) {
                val d = cantos[i * 2]; val lado = cantos[i * 2 + 1] * (w / 2 + 60) * d / foco
                val x = camX + cos(yaw) * d - sin(yaw) * lado
                val y = camY + sin(yaw) * d + cos(yaw) * lado
                src[i * 2] = x * k; src[i * 2 + 1] = y * k
                proj(x, y, 0f, dst, i * 2)
            }
            val m = Matrix(); m.setPolyToPoly(src, 0, dst, 0, 4)
            val tinta = Paint(Paint.FILTER_BITMAP_FLAG)
            tinta.shader = BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val q = Path(); q.moveTo(src[0], src[1]); for (i in 1..3) q.lineTo(src[i * 2], src[i * 2 + 1]); q.close()
            c.save(); c.concat(m); c.drawPath(q, tinta); c.restore()
        }
        val lista = ArrayList<Pair<Float, () -> Unit>>()
        paredes.forEach { bloco(lista, c, it, 85f, 0xFFD9795B.toInt(), 0xFFA9543F.toInt()) }
        carros.forEach { bloco(lista, c, it, 30f, 0xFF9E2433.toInt(), 0xFF6B1622.toInt()) }
        val o = FloatArray(2)
        for ((x, y, n) in chaoArmas) {
            val d = proj(x, y, 8f, o, 0)
            if (d < 40 || d > 900) continue
            val sx = o[0]; val sy = o[1]
            lista.add(d to { oval(c, sx - 9000 / d, sy - 2500 / d, sx + 9000 / d, sy + 2500 / d, 0x77FFE24A); arma(c, n, sx, sy - 2500 / d, 130 / d, 0f) })
        }
        mirado = null
        var perto = 9999f
        todos.forEachIndexed { n, s ->
            if (n == 0 || !s.vivo) return@forEachIndexed
            val z = if (fase == Fase.QUEDA) (4 - relogio) * 90 else if (s.salto > 0) sin(s.salto / 0.6f * 3.14f) * 30 else 0f
            val d = proj(s.x, s.y, z, o, 0)
            if (d < 40 || d > 1600) return@forEachIndexed
            val sx = o[0]; val pe = o[1]
            val h = (if (s.agachado) 55f else 78f) * foco / d
            if (abs(sx - w / 2) < max(25f, h * 0.2f) && d < perto && d - 140 < armas[eu.arma].alcance && visivel(eu, s)) { mirado = s; perto = d }
            lista.add(d to {
                oval(c, sx - h / 5, pe - h / 20, sx + h / 5, pe + h / 20, 0x66000000)
                if (sprites.isNotEmpty()) { p.color = Color.WHITE; c.drawBitmap(sprites[2 + n % 4], null, RectF(sx - h / 4, pe - h, sx + h / 4, pe), p) }
                else boneco(c, sx, pe - h / 3, false, s.agachado, n, 0f)
                ret(c, sx - h / 5, pe - h - 8, sx - h / 5 + s.vida * h * 0.004f, pe - h - 3, 0xFFFF4B55.toInt())
            })
        }
        lista.sortByDescending { it.first }
        lista.forEach { it.second() }
        p.strokeWidth = 3f; p.color = 0xFFFFE066.toInt()
        val f = FloatArray(4)
        tiros.forEach {
            if (hypot(it.x1 - eu.x, it.y1 - eu.y) > 5 && proj(it.x1, it.y1, 45f, f, 0) > 20 && proj(it.x2, it.y2, 45f, f, 2) > 20)
                c.drawLine(f[0], f[1], f[2], f[3], p)
        }
        ret(c, 0f, 0f, w, 720f, intArrayOf(0x22FF8C00, 0x5505052D, 0x550A192D)[modo])
        ceu(c)
        heroi(c)
        hud(c)
    }

    private fun heroi(c: Canvas) {
        val anda = movX != 0f || movY != 0f
        val passo = if (anda && fase == Fase.JOGO) abs(sin(tempo * if (correr) 14 else 9)) * 16 else 0f
        val baixo = eu.agachado || (fase == Fase.JOGO && relogio < 0.8f)
        val topo = 250f - passo + (if (baixo) 80f else 0f) - (if (eu.salto > 0) sin(eu.salto / 0.6f * 3.14f) * 80 else 0f)
        val esq = w / 2 - 440
        if (fase == Fase.QUEDA) { p.color = 0xFFD62839.toInt(); c.drawArc(w / 2 - 260, 90f, w / 2 + 160, 420f, 180f, 180f, true, p) }
        if (!mira) costas?.let { p.color = Color.WHITE; p.isFilterBitmap = true; c.drawBitmap(it, null, RectF(esq, topo, esq + 500, topo + 500), p) }
        val ax = if (mira) w / 2 + 60 else esq + 400
        val ay = if (mira) 520f else topo + 250
        arma(c, slots[sel], ax, ay, if (mira) 2.2f else 1.25f, if (mira) -38f else -14f)
        if (clarao > 0) { clarao -= 0.02f; bola(c, ax + 150, ay - 55, 26f, 0xCCFFC53D.toInt()); bola(c, ax + 150, ay - 55, 12f, Color.WHITE) }
    }

    private fun ceu(c: Canvas) {
        
        if (modo == 1) {
            bola(c, w / 2 + 240, 130f, 40f, Color.rgb(245, 245, 220))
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
        texto(c, "${todos.count { it.vivo }}/50 VIVOS", w / 2, 40f, 30f)
        if (fase == Fase.AVIAO) texto(c, "AVIÃO CG-07 • ${modos[modo]}", w / 2, 680f, 36f)
        if (fase == Fase.JOGO || fase == Fase.QUEDA) {
            texto(c, "ZONA ${((zona - 150) / 15).toInt()}s", w / 2, 68f, 20f, 0xFF8EC5FF.toInt())
            texto(c, "Lv.72 CRIMILDO  ${eu.vida.toInt()}/200", 170f, 34f, 22f)
            ret(c, 20f, 44f, 320f, 60f, 0xAA000000.toInt()); ret(c, 20f, 44f, 20 + eu.vida.coerceAtLeast(0f) * 1.5f, 60f, 0xFF4CE05A.toInt())
            ret(c, 20f, 66f, 20 + colete * 3, 76f, 0xFF62B6FF.toInt())
            avisos.forEachIndexed { i, a -> texto(c, a.first, 170f, 116f + i * 26, 20f) }
            val mx = w - 105
            val q = Path(); q.addCircle(mx, 105f, 85f, Path.Direction.CW)
            c.save(); c.clipPath(q)
            chao?.let { p.color = Color.WHITE; c.drawBitmap(it, null, RectF(mx - eu.x * 0.12f, 105 - eu.y * 0.12f, mx + (4000 - eu.x) * 0.12f, 105 + (4000 - eu.y) * 0.12f), p) }
            c.restore()
            p.style = Paint.Style.STROKE; p.strokeWidth = 4f; bola(c, mx, 105f, 85f, Color.WHITE); p.style = Paint.Style.FILL
            forma(c, Color.YELLOW, mx + cos(yaw) * 14, 105 + sin(yaw) * 14, mx + cos(yaw + 2.5f) * 9, 105 + sin(yaw + 2.5f) * 9, mx + cos(yaw - 2.5f) * 9, 105 + sin(yaw - 2.5f) * 9)
        }
        if (fase == Fase.JOGO) {
            val cor = if (mirado != null) Color.RED else Color.WHITE
            p.style = Paint.Style.STROKE; p.strokeWidth = 3f; bola(c, w / 2, 280f, 16f, cor); p.style = Paint.Style.FILL
            bola(c, w / 2, 280f, 3f, cor)
            bola(c, 170f, 560f, 90f, 0x40FFFFFF); bola(c, 170 + movX * 60, 560 + movY * 60, 35f, 0x99FFFFFF.toInt())
            bola(c, w - 190, 500f, 80f, 0xDDD62839.toInt()); texto(c, "FOGO", w - 190, 510f, 30f)
            botoes().forEach { (t, x, y) -> bola(c, x, y, 48f, 0xCC16121C.toInt()); texto(c, t, x, y + 6, 16f) }
            for (i in 0..1) {
                val x = w / 2 - 200 + i * 205
                caixa(c, x, 620f, x + 195, 710f, 12f, if (i == sel) 0xDD7A1C28.toInt() else 0xBB101014.toInt())
                arma(c, slots[i], x + 85, 658f, 0.6f, 0f)
                texto(c, "${armas[slots[i]].nome} ${balas[i]}/120", x + 97, 701f, 17f)
            }
            if (recarga > 0) texto(c, "A RECARREGAR...", w / 2, 350f, 22f)
            apanhavel()?.let { caixa(c, w / 2 - 130, 545f, w / 2 + 130, 600f, 12f, 0xEEFFCD00.toInt()); texto(c, "APANHAR ${armas[it.third].nome}", w / 2, 581f, 24f, Color.BLACK) }
        }
        if (fase == Fase.FIM) {
            ret(c, 0f, 0f, w, 720f, 0xAA000000.toInt())
            texto(c, if (lugar == 1) "VITÓRIA!" else "FICASTE EM #$lugar", w / 2, 370f, if (lugar == 1) 150f else 80f, Color.YELLOW)
            texto(c, "Toca para voltar ao lobby", w / 2, 500f, 30f)
        }
    }

    private fun botoes() = listOf(
        Triple("SALTAR", w - 60, 420f), Triple("BAIXAR", w - 70, 600f), Triple("CORRER", w - 320, 570f),
        Triple("CURA", w - 330, 450f), Triple("RECARGA", w - 200, 360f), Triple("MIRA", w - 60, 290f))

    private fun apanhavel() = chaoArmas.firstOrNull { hypot(it.first - eu.x, it.second - eu.y) < 55 }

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
        texto(c, "toca para mudar • 50 jogadores", w * 0.735f, 311f, 12f, Color.BLACK)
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
                else tocar(id, x, y)
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) {
                val pid = e.getPointerId(k)
                if (pid == joyId) {
                    val dx = e.getX(k) / u - joyX
                    val dy = e.getY(k) / u - joyY
                    val d = max(hypot(dx, dy), 60f)
                    movX = dx / d; movY = dy / d
                } else if (pid == olharId) {
                    val nx = e.getX(k) / u
                    yaw += (nx - olharX) * if (mira) 0.002f else 0.006f
                    olharX = nx
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (id == joyId) { joyId = -1; movX = 0f; movY = 0f }
                if (id == fogoId) fogoId = -1
                if (id == olharId) olharId = -1
            }
        }
        true
    }

    private fun tocar(id: Int, x: Float, y: Float) {
        if (x < w * 0.35f) { joyId = id; joyX = x; joyY = y; return }
        if (fase == Fase.JOGO) {
            val item = apanhavel()
            if (item != null && abs(x - w / 2) < 130 && y > 545 && y < 600) {
                chaoArmas.remove(item); slots[sel] = item.third; balas[sel] = pente[item.third]; recarga = 0f; return
            }
            if (y > 620 && abs(x - w / 2) < 205) { sel = if (x < w / 2) 0 else 1; recarga = 0f; return }
            val b = botoes().firstOrNull { hypot(x - it.second, y - it.third) < 55 }
            when (b?.first) {
                "SALTAR" -> if (eu.salto <= 0) eu.salto = 0.6f
                "BAIXAR" -> eu.agachado = !eu.agachado
                "CORRER" -> correr = !correr
                "CURA" -> if (cura <= 0) { eu.vida = min(200f, eu.vida + 60); cura = 30f }
                "RECARGA" -> if (recarga <= 0) recarga = 1.5f
                "MIRA" -> mira = !mira
            }
            if (b != null) return
            if (hypot(x - (w - 190), y - 500) < 90) fogoId = id
        }
        olharId = id; olharX = x
    }
}
