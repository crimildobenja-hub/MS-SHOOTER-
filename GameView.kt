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
        Triple("MONTE CENTRAL", 2000f, 2000f), Triple("BAIXA", 900f, 900f), Triple("POLANA", 2000f, 650f),
        Triple("MATOLA", 3100f, 900f), Triple("AEROPORTO", 3350f, 2000f), Triple("CATEMBE", 3100f, 3100f),
        Triple("COSTA DO SOL", 2000f, 3350f), Triple("TOFO", 900f, 3100f), Triple("MAFALALA", 650f, 2000f))

    private val paredes = ArrayList<RectF>()
    private val carros = ArrayList<RectF>()
    private val casas = ArrayList<RectF>()
    private val todos = ArrayList<Soldado>()
    private val tiros = ArrayList<Tiro>()
    private val avisos = ArrayList<Pair<String, Float>>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fundoId = resources.getIdentifier("lobby", "drawable", context.packageName)
    private val fundo: Bitmap? = if (fundoId != 0) BitmapFactory.decodeResource(resources, fundoId) else null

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
            val x = 2000 + cos(i * 0.52f) * 330
            val y = 2000 + sin(i * 0.52f) * 330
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
            val c = holder.lockCanvas() ?: continue
            synchronized(todos) {
                u = height / 720f; w = width / u
                atualizar(dt)
                c.save(); c.scale(u, u); desenhar(c); c.restore()
            }
            holder.unlockCanvasAndPost(c)
            Thread.sleep(8)
        }
    }

    private fun comecar() {
        todos.clear(); tiros.clear(); avisos.clear()
        for (i in 0 until 50) {
            val s = Soldado(if (i == 0) "CRIMILDO" else "BOT$i", 2000f, 2000f, if (i == 0) 3 else Random.nextInt(6))
            val a = Random.nextFloat() * 6.28f
            val r = 60 + Random.nextFloat() * 420
            s.tx = 2000 + cos(a) * r; s.ty = 2000 + sin(a) * r
            todos.add(s)
        }
        eu = todos[0]; eu.tx = 2000f; eu.ty = 2000f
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
            if (hypot(s.x - 2000, s.y - 2000) > zona) ferir(s, 6 * dt, "ZONA")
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
            if (hypot(s.x - 2000, s.y - 2000) > zona - 80) a = atan2(2000 - s.y, 2000 - s.x)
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

    private fun boneco(c: Canvas, x: Float, y: Float, k: Float, heroi: Boolean, baixo: Boolean) {
        c.save(); c.translate(x, y); c.scale(k, k * if (baixo) 0.75f else 1f)
        ret(c, -10f, 8f, -2f, 26f, Color.BLACK); ret(c, 2f, 8f, 10f, 26f, Color.BLACK)
        ret(c, -13f, -10f, 13f, 12f, if (heroi) Color.rgb(25, 25, 28) else Color.rgb(60, 80, 130))
        ret(c, -3f, -10f, 3f, 12f, if (heroi) Color.rgb(200, 30, 40) else Color.LTGRAY)
        bola(c, 0f, -20f, 11f, Color.rgb(190, 135, 95))
        p.color = Color.rgb(15, 10, 10)
        for (i in -2..2) {
            val h = Path()
            h.moveTo(i * 5f - 6, -24f); h.lineTo(i * 8f, -44f + abs(i) * 3); h.lineTo(i * 5f + 6, -24f)
            c.drawPath(h, p)
        }
        ret(c, -6f, -21f, -2f, -18f, Color.BLACK); ret(c, 2f, -21f, 6f, -18f, Color.BLACK)
        if (heroi) {   // dragãozinho branco no ombro
            bola(c, 15f, -9f, 7f, Color.WHITE); bola(c, 18f, -18f, 6f, Color.WHITE)
            bola(c, 20f, -19f, 1.5f, Color.BLUE); ret(c, 20f, -10f, 30f, -6f, Color.WHITE)
        }
        c.restore()
    }

    private fun desenhar(c: Canvas) {
        if (fase == Fase.LOBBY) { lobby(c); return }
        val camX = if (fase == Fase.AVIAO) 2000f else eu.x
        val camY = if (fase == Fase.AVIAO) 2000f else eu.y
        c.drawColor(Color.rgb(20, 90, 140))
        c.save(); c.translate(w / 2 - camX, 360 - camY)
        bola(c, 2000f, 2000f, 1960f, Color.rgb(225, 200, 140))
        bola(c, 2000f, 2000f, 1880f, Color.rgb(65, 135, 60))
        bola(c, 2000f, 2000f, 260f, Color.rgb(110, 105, 100))
        bola(c, 2000f, 2000f, 90f, Color.rgb(225, 230, 235))
        casas.forEach { ret(c, it.left, it.top, it.right, it.bottom, Color.rgb(165, 125, 90)) }
        paredes.forEach { ret(c, it.left, it.top, it.right, it.bottom, Color.rgb(90, 55, 40)) }
        carros.forEach { ret(c, it.left, it.top, it.right, it.bottom, Color.rgb(170, 45, 45)) }
        // luz do modo de queda
        val luz = listOf(Color.argb(60, 255, 140, 0), Color.argb(130, 5, 5, 45), Color.argb(120, 10, 25, 45))[modo]
        ret(c, 0f, 0f, 4000f, 4000f, luz)
        if (modo > 0) casas.forEach {
            ret(c, it.left + 25, it.top + 40, it.left + 50, it.top + 65, Color.rgb(255, 215, 80))
            if (modo == 2) ret(c, it.left + 25, it.bottom + 10, it.left + 50, it.bottom + 60, Color.argb(60, 255, 215, 80))
        }
        locais.forEach { texto(c, it.first, it.second, it.third - 230, 34f) }
        if (fase != Fase.AVIAO) for (s in todos) {
            if (!s.vivo) continue
            val ajoelhado = fase == Fase.JOGO && relogio < 0.8f
            val alto = if (fase == Fase.QUEDA) (4 - relogio) * 60 else if (s.salto > 0) sin(s.salto / 0.6f * 3.14f) * 25 else 0f
            bola(c, s.x, s.y + 24, 13f, Color.argb(80, 0, 0, 0))
            if (ajoelhado) for (i in 0..5) bola(c, s.x - 30 + i * 12, s.y + 24, 6 + relogio * 14, Color.argb(90, 210, 190, 150))
            boneco(c, s.x, s.y - alto, 1f, s === eu, s.agachado || ajoelhado)
            if (fase == Fase.QUEDA) {
                p.color = Color.rgb(190, 30, 40)
                c.drawArc(s.x - 35, s.y - alto - 85, s.x + 35, s.y - alto - 35, 180f, 180f, true, p)
            } else {
                p.strokeWidth = 6f; p.color = Color.DKGRAY
                c.drawLine(s.x, s.y, s.x + s.ax * 28, s.y + s.ay * 28, p)
                ret(c, s.x - 20, s.y - 54, s.x - 20 + s.vida * 0.4f, s.y - 49, if (s === eu) Color.GREEN else Color.RED)
            }
        }
        p.strokeWidth = 3f; p.color = Color.YELLOW
        tiros.forEach { c.drawLine(it.x1, it.y1, it.x2, it.y2, p) }
        p.style = Paint.Style.STROKE; p.strokeWidth = 12f
        bola(c, 2000f, 2000f, zona, Color.argb(200, 80, 140, 255))
        p.style = Paint.Style.FILL
        c.restore()
        ceu(c)
        hud(c)
    }

    private fun ceu(c: Canvas) {
        if (modo == 0) bola(c, w - 180, 130f, 55f, Color.argb(170, 255, 170, 50))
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
            ret(c, x - 90, 200f, x + 90, 240f, Color.LTGRAY); ret(c, x - 20, 140f, x + 20, 300f, Color.GRAY)
            texto(c, "AVIÃO CG-07 • ${modos[modo]}", w / 2, 360f, 40f)
        }
        if (fase == Fase.JOGO) {
            bola(c, 170f, 560f, 90f, Color.argb(60, 255, 255, 255))
            bola(c, 170 + movX * 60, 560 + movY * 60, 35f, Color.argb(150, 255, 255, 255))
            botao(c, w - 130, 560f, "FOGO"); botao(c, w - 280, 620f, "SALTAR")
            botao(c, w - 280, 480f, "BAIXAR"); botao(c, w - 130, 400f, "ARMA")
            texto(c, "${armas[eu.arma].nome}  •  VIDA ${eu.vida.toInt()}", w / 2, 690f, 28f)
        }
        if (fase == Fase.FIM) {
            ret(c, 0f, 0f, w, 720f, Color.argb(170, 0, 0, 0))
            texto(c, if (lugar == 1) "VITÓRIA!" else "FICASTE EM #$lugar", w / 2, 370f,
                if (lugar == 1) 150f else 80f, Color.YELLOW)
            texto(c, "Toca para voltar ao lobby", w / 2, 500f, 30f)
        }
    }

    private fun botao(c: Canvas, x: Float, y: Float, t: String) {
        bola(c, x, y, 62f, Color.argb(130, 200, 30, 40)); texto(c, t, x, y + 8, 22f)
    }

    private fun lobby(c: Canvas) {
        c.drawColor(Color.rgb(35, 15, 55))
        if (fundo != null) c.drawBitmap(fundo, null, RectF(0f, 0f, w, 720f), p)
        else boneco(c, w / 2, 440f, 6f, true, false)
        texto(c, "CREATOR CRIMILDO", 300f, 90f, 46f, Color.rgb(255, 90, 110))
        texto(c, "MAPUTO • MOÇAMBIQUE", 300f, 135f, 28f)
        // bandeira de Moçambique (simplificada)
        val x = w - 280
        ret(c, x, 40f, x + 220, 87f, Color.rgb(0, 150, 100))
        ret(c, x, 90f, x + 220, 130f, Color.BLACK)
        ret(c, x, 133f, x + 220, 180f, Color.rgb(255, 210, 0))
        val t = Path(); t.moveTo(x, 40f); t.lineTo(x + 100, 110f); t.lineTo(x, 180f)
        p.color = Color.rgb(210, 20, 40); c.drawPath(t, p)
        texto(c, "★", x + 34, 125f, 48f, Color.YELLOW)
        ret(c, 40f, 580f, 420f, 660f, Color.argb(220, 90, 40, 150))
        texto(c, "QUEDA: ${modos[modo]}", 230f, 630f, 26f)
        ret(c, w - 420, 560f, w - 40, 670f, Color.rgb(255, 205, 0))
        texto(c, "START", w - 230, 638f, 60f, Color.BLACK)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean = synchronized(todos) {
        val i = e.actionIndex
        val id = e.getPointerId(i)
        val x = e.getX(i) / u
        val y = e.getY(i) / u
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (fase == Fase.LOBBY) {
                    if (y > 540 && x < 440) modo = (modo + 1) % 3
                    if (y > 540 && x > w - 440) comecar()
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
