package com.nexus.os.core.code

import com.nexus.os.core.util.fold

/** Lo que una página necesita saber de ti. Lo que falte se dice en la propia página en vez de inventarse. */
data class Site(val name: String, val palette: Palette = Palette.NIGHT, val font: WebFont = WebFont.MODERN, val whatsapp: String = "", val money: String = "S/") {
    val title = name.replace(Regex("[<>&\"\\\\$\\n]"), "").trim().ifEmpty { "Mi página" }
}

/** Secciones listas para usar. Cada una es HTML normal: se cambia con el dedo, a mano o con la IA. */
enum class WebBlock(val label: String, val detail: String, /** Necesita bloques.js. */ val script: Boolean = false) {
    PORTADA("Portada", "Título grande, texto y un botón"),
    CATALOGO("Catálogo con carrito", "Productos con precio, buscador y pedido por WhatsApp", true),
    SERVICIOS("Servicios o ventajas", "Tarjetas con icono, título y texto"),
    GALERIA("Galería", "Fotos en cuadrícula"),
    TEXTO("Texto", "Un título y uno o dos párrafos"),
    PREGUNTAS("Preguntas frecuentes", "Se abren al tocarlas"),
    CONTACTO("Contacto", "Dirección, horario y botón de WhatsApp", true),
    FORMULARIO("Formulario", "Prepara un mensaje de WhatsApp; no guarda datos", true);

    val id get() = name.lowercase()
    /** El HTML del bloque y las imágenes de ejemplo que usa. */
    fun build(site: Site): Pair<String, Map<String, String>> = WebBlocks.build(this, site)
}

object WebBlocks {
    const val CSS_FILE = "bloques.css"; const val JS_FILE = "bloques.js"

    /** Una imagen de ejemplo dibujada aquí mismo: se cambia por tu foto y no depende de internet. */
    private fun art(symbol: String, a: String, b: String) = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 400 300\">\n  <defs>\n    <linearGradient id=\"f\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">\n      <stop offset=\"0\" stop-color=\"$a\"/>\n      <stop offset=\"1\" stop-color=\"$b\"/>\n    </linearGradient>\n  </defs>\n  <rect width=\"400\" height=\"300\" fill=\"url(#f)\"/>\n  <text x=\"200\" y=\"195\" font-size=\"130\" text-anchor=\"middle\">$symbol</text>\n</svg>\n"

    private class Item(val name: String, val about: String, val price: String, val kind: String, val symbol: String, val a: String, val b: String)
    private val ITEMS = listOf(
        Item("Café tostado", "Bolsa de 250 g, molido o en grano", "18.00", "Alimentos", "☕", "#6b4226", "#c08552"), Item("Miel de abeja", "Frasco de 500 g, sin azúcar añadida", "25.00", "Alimentos", "🍯", "#b5651d", "#f4b942"),
        Item("Polo de algodón", "Tallas S, M, L y XL", "39.90", "Ropa", "👕", "#1d3557", "#457b9d"), Item("Gorra bordada", "Ajustable, varios colores", "29.90", "Ropa", "🧢", "#5f0f40", "#9a031e"),
        Item("Taza de cerámica", "350 ml, apta para microondas", "22.00", "Hogar", "🍵", "#2a6f5e", "#74c69d"), Item("Planta en maceta", "Interior, riego una vez por semana", "35.00", "Hogar", "🪴", "#386641", "#a7c957"))

    fun product(name: String, about: String, price: String, kind: String, image: String, money: String) = "<article class=\"producto\" data-categoria=\"${Html.quote(kind)}\">\n  <img src=\"${Html.quote(image)}\" alt=\"${Html.quote(name)}\" loading=\"lazy\">\n  <h3 class=\"nombre\">${Html.escape(name)}</h3>\n  <p class=\"descripcion\">${Html.escape(about)}</p>\n  <p class=\"precio\">${Html.escape(money)} ${Html.escape(price)}</p>\n  <button type=\"button\" class=\"boton\" data-agregar>Agregar</button>\n</article>"
    private fun pad(t: String, by: String) = t.lines().joinToString("\n") { if (it.isEmpty()) it else by + it }

    fun build(b: WebBlock, s: Site): Pair<String, Map<String, String>> {
        val images = LinkedHashMap<String, String>()
        fun open(extra: String = "") = "<section class=\"bloque$extra\" data-bloque=\"${b.id}\" id=\"${b.id}\">\n"
        val html = when (b) {
            WebBlock.PORTADA -> open(" portada") + "  <p class=\"etiqueta\">Bienvenido</p>\n  <h1>${Html.escape(s.title)}</h1>\n  <p class=\"entrada\">Cuenta en una frase qué ofreces y por qué te deberían elegir.</p>\n  <p class=\"acciones\">\n    <a class=\"boton\" href=\"#contenido\">Ver más</a>\n  </p>\n</section>"
            WebBlock.CATALOGO -> open() + "  <h2>Nuestros productos</h2>\n  <input class=\"buscador\" type=\"search\" data-buscar placeholder=\"Buscar un producto\" aria-label=\"Buscar un producto\">\n  <div class=\"categorias\" data-categorias></div>\n  <div class=\"productos\">\n" +
                ITEMS.mapIndexed { i, x -> val f = "img/producto-${i + 1}.svg"; images[f] = art(x.symbol, x.a, x.b); pad(product(x.name, x.about, x.price, x.kind, f, s.money), "    ") }.joinToString("\n") + "\n  </div>\n  <p class=\"vacio\" data-vacio hidden>No hay productos con ese nombre.</p>\n" +
                "  <aside class=\"carrito\" data-carrito hidden aria-label=\"Tu pedido\">\n    <div class=\"carrito-barra\">\n      <span><strong data-cantidad>0</strong> en tu pedido</span>\n      <strong data-total>${Html.escape(s.money)} 0.00</strong>\n      <button type=\"button\" class=\"boton\" data-ver>Ver pedido</button>\n    </div>\n    <div class=\"carrito-detalle\" data-detalle hidden>\n      <ul data-lista></ul>\n      <button type=\"button\" class=\"boton ancho\" data-pedir>Pedir por WhatsApp</button>\n      <p class=\"nota\" data-nota>Se abrirá WhatsApp con tu pedido escrito. Aquí no se cobra nada.</p>\n      <button type=\"button\" class=\"enlace\" data-vaciar>Vaciar pedido</button>\n    </div>\n  </aside>\n</section>"
            WebBlock.SERVICIOS -> open() + "  <h2>Lo que ofrecemos</h2>\n  <div class=\"tarjetas\">\n" + listOf(Triple("🚚", "Entrega en tu zona", "Explica a qué lugares llegas y en cuánto tiempo."), Triple("💬", "Atención directa", "Di por dónde te pueden escribir y en qué horario."), Triple("🔒", "Trato claro", "Cuenta cómo se paga y qué pasa si algo no llega bien.")).joinToString("\n") { (i, t, d) -> "    <article class=\"tarjeta\">\n      <span class=\"icono\" aria-hidden=\"true\">$i</span>\n      <h3>$t</h3>\n      <p>$d</p>\n    </article>" } + "\n  </div>\n</section>"
            WebBlock.GALERIA -> open() + "  <h2>Galería</h2>\n  <div class=\"galeria\">\n" + listOf(Triple("🏔️", "#264653", "#2a9d8f"), Triple("🌵", "#bc6c25", "#dda15e"), Triple("🎨", "#6a4c93", "#c77dff"), Triple("📷", "#343a40", "#868e96")).mapIndexed { i, (e, x, y) -> val f = "img/galeria-${i + 1}.svg"; images[f] = art(e, x, y); "    <figure>\n      <img src=\"$f\" alt=\"Imagen ${i + 1}\" loading=\"lazy\">\n      <figcaption>Título de la imagen ${i + 1}</figcaption>\n    </figure>" }.joinToString("\n") + "\n  </div>\n</section>"
            WebBlock.TEXTO -> open() + "  <h2>Sobre nosotros</h2>\n  <p>Escribe quién eres, desde cuándo trabajas en esto y qué te hace diferente.</p>\n  <p>Un segundo párrafo ayuda a contar algo más personal.</p>\n</section>"
            WebBlock.PREGUNTAS -> open() + "  <h2>Preguntas frecuentes</h2>\n" + listOf("¿Hacen entregas?" to "Explica las zonas, el costo y el tiempo.", "¿Cómo se paga?" to "Escribe los medios de pago que aceptas.", "¿Puedo cambiar un producto?" to "Cuenta en qué casos y en cuántos días.").joinToString("\n") { (q, a) -> "  <details>\n    <summary>$q</summary>\n    <p>$a</p>\n  </details>" } + "\n</section>"
            WebBlock.CONTACTO -> open() + "  <h2>Contacto</h2>\n  <ul class=\"datos\">\n    <li><span aria-hidden=\"true\">📍</span> Escribe tu dirección o zona</li>\n    <li><span aria-hidden=\"true\">🕒</span> Escribe tu horario</li>\n  </ul>\n  <button type=\"button\" class=\"boton\" data-escribir>Escribir por WhatsApp</button>\n  <p class=\"nota\" data-aviso hidden></p>\n</section>"
            WebBlock.FORMULARIO -> open() + "  <h2>Escríbenos</h2>\n  <form data-formulario>\n    <label>Tu nombre\n      <input name=\"nombre\" autocomplete=\"name\" required maxlength=\"80\">\n    </label>\n    <label>Tu mensaje\n      <textarea name=\"mensaje\" rows=\"4\" required maxlength=\"800\"></textarea>\n    </label>\n    <button class=\"boton\">Preparar mensaje</button>\n    <p class=\"nota\" data-aviso>Se abrirá WhatsApp con tu mensaje. Esta página no guarda tus datos.</p>\n  </form>\n</section>"
        }
        return html to images
    }

    /** Página completa con esas secciones. */
    fun page(s: Site, blocks: List<WebBlock>): Map<String, String> {
        val out = LinkedHashMap<String, String>(); val parts = blocks.map { it to it.build(s) }; val hero = parts.firstOrNull { it.first == WebBlock.PORTADA }; val rest = parts.filter { it.first != WebBlock.PORTADA }
        val menu = rest.filter { it.first != WebBlock.TEXTO || rest.size < 4 }.take(4).joinToString("\n") { (b, _) -> "      <a href=\"#${b.id}\">${short(b)}</a>" }; val first = rest.firstOrNull()?.first?.id ?: "inicio"
        fun indent(t: String) = pad(t, "    ")
        out["index.html"] = "<!DOCTYPE html>\n<html lang=\"es\">\n<head>\n  <meta charset=\"utf-8\">\n  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n  <title>${Html.escape(s.title)}</title>\n  <meta name=\"description\" content=\"${Html.quote(s.title)}\">\n  <link rel=\"stylesheet\" href=\"estilo.css\">\n  <link rel=\"stylesheet\" href=\"$CSS_FILE\">\n</head>\n<body data-whatsapp=\"${Html.quote(s.whatsapp)}\" data-moneda=\"${Html.quote(s.money)}\">\n" +
            "  <header class=\"cabecera\">\n    <a class=\"marca\" href=\"#inicio\">${Html.escape(s.title)}</a>\n" + (if (menu.isEmpty()) "" else "    <nav aria-label=\"Secciones\">\n$menu\n    </nav>\n") + "  </header>\n\n  <main id=\"inicio\">\n" + listOfNotNull(hero?.second?.first?.replace("#contenido", "#$first")?.let(::indent)).plus(rest.map { indent(it.second.first) }).joinToString("\n\n") + "\n  </main>\n\n" +
            "  <footer class=\"pie\">\n    <p>${Html.escape(s.title)}</p>\n  </footer>\n  <script src=\"$JS_FILE\"></script>\n</body>\n</html>\n"
        out["estilo.css"] = base(s); out[CSS_FILE] = CSS; out[JS_FILE] = JS; parts.forEach { out += it.second.second }; return out
    }
    private fun short(b: WebBlock) = when (b) { WebBlock.CATALOGO -> "Productos"; WebBlock.SERVICIOS -> "Servicios"; WebBlock.GALERIA -> "Trabajos"; WebBlock.TEXTO -> "Nosotros"; WebBlock.PREGUNTAS -> "Preguntas"; WebBlock.FORMULARIO -> "Escríbenos"; else -> b.label }

    fun base(s: Site) = ":root {\n" + (s.palette.values + ("letra" to s.font.css)).entries.joinToString("") { "  --${it.key}: ${it.value};\n" } + "}\n\n" + BASE
    private val BASE = """
* {
  box-sizing: border-box;
}

html {
  scroll-behavior: smooth;
}

body {
  margin: 0;
  background: var(--fondo);
  color: var(--texto);
  font-family: var(--letra);
  font-size: 1rem;
  line-height: 1.55;
}

img {
  max-width: 100%;
  display: block;
}

a {
  color: inherit;
}
""".trimStart()

    /** Se puede añadir a cualquier página: todos los colores tienen un valor de reserva. */
    val CSS = """
/* Estilos de las secciones de NEXUS. Los colores salen de las variables de :root. */
.cabecera *,
.bloque,
.bloque * {
  box-sizing: border-box;
}

.cabecera {
  position: sticky;
  top: 0;
  z-index: 5;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 20px;
  align-items: center;
  justify-content: space-between;
  padding: 12px 20px;
  background: var(--fondo, #0c0c0e);
  border-bottom: 1px solid var(--borde, #2c2c33);
}

.cabecera .marca {
  font-size: 1.2rem;
  font-weight: 800;
  text-decoration: none;
}

.cabecera nav {
  display: flex;
  gap: 18px;
  max-width: 100%;
  overflow-x: auto;
  white-space: nowrap;
}

.cabecera nav a {
  padding: 6px 0;
  color: var(--suave, #b5b5bc);
  font-size: 0.95rem;
  text-decoration: none;
}

.bloque {
  max-width: 1080px;
  margin: 0 auto;
  padding: 36px 20px;
  scroll-margin-top: 70px;
}

.bloque h2 {
  margin: 0 0 16px;
  font-size: 1.6rem;
  line-height: 1.2;
}

.bloque.portada {
  padding-top: 64px;
  padding-bottom: 56px;
  text-align: center;
}

.bloque.portada h1 {
  margin: 8px 0 12px;
  font-size: clamp(2.2rem, 9vw, 4rem);
  line-height: 1.08;
  overflow-wrap: break-word;
}

.bloque.portada .entrada {
  max-width: 36em;
  margin: 0 auto;
  color: var(--suave, #b5b5bc);
  font-size: 1.1rem;
}

.bloque .etiqueta {
  display: inline-block;
  margin: 0;
  padding: 4px 12px;
  border: 1px solid var(--acento, #d81630);
  border-radius: 99px;
  font-size: 0.85rem;
}

.bloque .acciones {
  margin: 24px 0 0;
}

.bloque .boton {
  display: inline-block;
  min-height: 44px;
  padding: 11px 20px;
  border: 0;
  border-radius: 12px;
  background: var(--acento, #d81630);
  color: var(--sobre, #ffffff);
  font: inherit;
  font-weight: 700;
  text-align: center;
  text-decoration: none;
  cursor: pointer;
}

.bloque .boton:active {
  transform: scale(0.98);
}

.bloque .boton:focus-visible,
.bloque .enlace:focus-visible,
.bloque summary:focus-visible {
  outline: 3px solid var(--texto, #f7f7f9);
  outline-offset: 2px;
}

.bloque .ancho {
  width: 100%;
}

.bloque .enlace {
  display: block;
  min-height: 44px;
  margin: 4px auto 0;
  border: 0;
  background: none;
  color: var(--suave, #b5b5bc);
  font: inherit;
  text-decoration: underline;
}

.bloque .nota,
.bloque .vacio {
  color: var(--suave, #b5b5bc);
  font-size: 0.9rem;
}

.bloque .buscador,
.bloque form input,
.bloque form textarea {
  width: 100%;
  min-height: 46px;
  padding: 11px 14px;
  border: 1px solid var(--borde, #2c2c33);
  border-radius: 12px;
  background: var(--tarjeta, #19191d);
  color: var(--texto, #f7f7f9);
  font: inherit;
}

.bloque form {
  display: grid;
  gap: 14px;
  max-width: 560px;
}

.bloque .categorias {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 12px 0 18px;
}

.bloque .categorias button {
  min-height: 40px;
  padding: 6px 14px;
  border: 1px solid var(--borde, #2c2c33);
  border-radius: 99px;
  background: var(--tarjeta, #19191d);
  color: var(--texto, #f7f7f9);
  font: inherit;
  font-size: 0.9rem;
}

.bloque .categorias button[aria-pressed="true"] {
  border-color: var(--acento, #d81630);
  background: var(--acento, #d81630);
  color: var(--sobre, #ffffff);
}

.bloque .productos {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: 14px;
}

.bloque .producto,
.bloque .tarjeta,
.bloque .carrito,
.bloque details {
  color: var(--texto, #f7f7f9);
}

.bloque .producto {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding-bottom: 12px;
  border: 1px solid var(--borde, #2c2c33);
  border-radius: 16px;
  background: var(--tarjeta, #19191d);
}

.bloque .producto[hidden] {
  display: none;
}

.bloque .producto > * {
  margin-left: 12px;
  margin-right: 12px;
}

.bloque .producto img {
  width: 100%;
  margin: 0;
  aspect-ratio: 4 / 3;
  object-fit: cover;
}

.bloque .producto .nombre {
  margin-top: 10px;
  margin-bottom: 2px;
  font-size: 1rem;
  line-height: 1.25;
}

.bloque .producto .descripcion {
  flex: 1;
  margin-top: 0;
  margin-bottom: 6px;
  color: var(--suave, #b5b5bc);
  font-size: 0.86rem;
  line-height: 1.4;
}

.bloque .producto .precio {
  margin-top: 0;
  margin-bottom: 8px;
  font-size: 1.15rem;
  font-weight: 800;
}

.bloque .producto .boton {
  padding: 10px;
}

.bloque .carrito {
  position: fixed;
  right: 0;
  bottom: 0;
  left: 0;
  z-index: 10;
  max-height: 80vh;
  overflow: auto;
  padding: 12px 16px;
  border-top: 1px solid var(--borde, #2c2c33);
  background: var(--tarjeta, #19191d);
  box-shadow: 0 -8px 24px rgba(0, 0, 0, 0.3);
}

.bloque .carrito[hidden],
.bloque .carrito-detalle[hidden] {
  display: none;
}

.bloque .carrito-barra {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  justify-content: space-between;
  max-width: 1080px;
  margin: 0 auto;
}

.bloque .carrito-barra .boton {
  padding: 10px 14px;
}

.bloque .carrito-barra strong {
  white-space: nowrap;
}

.bloque .carrito-detalle {
  max-width: 560px;
  margin: 12px auto 0;
}

.bloque .carrito ul {
  margin: 0 0 12px;
  padding: 0;
  list-style: none;
}

.bloque .carrito li {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 6px 0;
  border-bottom: 1px solid var(--borde, #2c2c33);
}

.bloque .carrito li span {
  flex: 1;
}

.bloque .carrito li button {
  width: 44px;
  height: 44px;
  border: 1px solid var(--borde, #2c2c33);
  border-radius: 10px;
  background: none;
  color: inherit;
  font-size: 1.2rem;
}

.con-carrito {
  padding-bottom: 84px;
}

.bloque .tarjetas {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 14px;
}

.bloque .tarjeta {
  padding: 20px;
  border: 1px solid var(--borde, #2c2c33);
  border-radius: 16px;
  background: var(--tarjeta, #19191d);
}

.bloque .tarjeta h3 {
  margin: 8px 0 4px;
}

.bloque .tarjeta p {
  margin: 0;
  color: var(--suave, #b5b5bc);
}

.bloque .icono {
  font-size: 2rem;
}

.bloque .galeria {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: 12px;
}

.bloque .galeria figure {
  margin: 0;
}

.bloque .galeria img {
  width: 100%;
  aspect-ratio: 1;
  border-radius: 14px;
  object-fit: cover;
}

.bloque .galeria figcaption {
  margin-top: 6px;
  color: var(--suave, #b5b5bc);
  font-size: 0.9rem;
}

.bloque details {
  margin-bottom: 10px;
  padding: 0 16px;
  border: 1px solid var(--borde, #2c2c33);
  border-radius: 14px;
  background: var(--tarjeta, #19191d);
}

.bloque summary {
  padding: 13px 0;
  font-weight: 700;
  cursor: pointer;
}

.bloque .datos {
  margin: 0 0 18px;
  padding: 0;
  list-style: none;
}

.bloque .datos li {
  padding: 5px 0;
}

.pie {
  padding: 28px 20px;
  border-top: 1px solid var(--borde, #2c2c33);
  color: var(--suave, #b5b5bc);
  text-align: center;
}

@media (prefers-reduced-motion: reduce) {
  html {
    scroll-behavior: auto;
  }
}
""".trimStart()

    /** El pedido es una lista en el teléfono de quien compra. No cobra, no envía nada por su cuenta y lo dice. */
    val JS = """
// Carrito, buscador y mensajes de WhatsApp de las secciones de NEXUS.
// Los productos se leen de la página: para cambiar un precio basta con cambiar su texto.
(function () {
  'use strict';
  const cuerpo = document.body;
  const moneda = cuerpo.dataset.moneda || 'S/';
  const CLAVE = 'pedido:' + location.pathname;

  function limpio(texto) {
    return texto.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim();
  }

  // «S/ 1,250.50», «1.250,50» y «18» se entienden igual de bien.
  function numero(texto) {
    const t = (texto.match(/\d[\d.,]*/) || ['0'])[0].replace(/[.,]+$/, '');
    const decimal = t.match(/[.,](\d{1,2})$/);
    const entero = (decimal ? t.slice(0, -decimal[0].length) : t).replace(/[.,]/g, '');
    return Number(entero + '.' + (decimal ? decimal[1] : '0'));
  }

  function precio(valor) {
    return moneda + ' ' + valor.toFixed(2);
  }

  function telefono() {
    return (cuerpo.dataset.whatsapp || '').replace(/\D/g, '');
  }

  // Abre WhatsApp con el mensaje escrito. Quien compra decide si lo envía.
  function escribir(mensaje, aviso) {
    if (!telefono()) {
      if (aviso) {
        aviso.hidden = false;
        aviso.textContent = 'Esta página todavía no tiene un número de WhatsApp.';
      }
      return false;
    }
    location.href = 'https://wa.me/' + telefono() + '?text=' + encodeURIComponent(mensaje);
    return true;
  }

  document.querySelectorAll('[data-escribir]').forEach(function (boton) {
    boton.addEventListener('click', function () {
      escribir('Hola, vi tu página y quiero hacer una consulta.', boton.parentElement.querySelector('[data-aviso]'));
    });
  });

  document.querySelectorAll('[data-formulario]').forEach(function (formulario) {
    formulario.addEventListener('submit', function (evento) {
      evento.preventDefault();
      const datos = new FormData(formulario);
      escribir('Hola, soy ' + datos.get('nombre') + '. ' + datos.get('mensaje'), formulario.querySelector('[data-aviso]'));
    });
  });

  const carrito = document.querySelector('[data-carrito]');
  const productos = Array.from(document.querySelectorAll('.producto'));

  function dato(producto, clase) {
    const e = producto.querySelector('.' + clase);
    return e ? e.textContent.trim() : '';
  }

  // --- Buscador y categorías ---
  const buscador = document.querySelector('[data-buscar]');
  const vacio = document.querySelector('[data-vacio]');
  let categoria = '';

  function filtrar() {
    const q = buscador ? limpio(buscador.value) : '';
    let visibles = 0;
    productos.forEach(function (p) {
      const texto = limpio(dato(p, 'nombre') + ' ' + dato(p, 'descripcion'));
      p.hidden = (q !== '' && !texto.includes(q)) || (categoria !== '' && p.dataset.categoria !== categoria);
      if (!p.hidden) visibles += 1;
    });
    if (vacio) vacio.hidden = visibles > 0;
  }
  if (buscador) buscador.addEventListener('input', filtrar);

  const zona = document.querySelector('[data-categorias]');
  const nombres = Array.from(new Set(productos.map(function (p) { return p.dataset.categoria; }).filter(Boolean)));
  if (zona && nombres.length > 1) {
    [''].concat(nombres).forEach(function (nombre) {
      const b = document.createElement('button');
      b.type = 'button';
      b.textContent = nombre || 'Todo';
      b.setAttribute('aria-pressed', String(nombre === ''));
      b.addEventListener('click', function () {
        categoria = nombre;
        zona.querySelectorAll('button').forEach(function (x) { x.setAttribute('aria-pressed', String(x === b)); });
        filtrar();
      });
      zona.appendChild(b);
    });
  }

  // --- Pedido ---
  if (!carrito) return;
  function leer() {
    try {
      const x = JSON.parse(localStorage.getItem(CLAVE));
      return x && typeof x === 'object' ? x : {};
    } catch (e) {
      return {};
    }
  }
  let pedido = leer();

  // Solo cuenta lo que sigue a la venta, y siempre con su precio actual.
  function lineas() {
    return productos.map(function (p) {
      const nombre = dato(p, 'nombre');
      return { nombre: nombre, cantidad: Math.max(0, Math.floor(Number(pedido[nombre]) || 0)), precio: numero(dato(p, 'precio')) };
    }).filter(function (l) { return l.cantidad > 0; });
  }

  function total(filas) {
    return filas.reduce(function (suma, l) { return suma + l.cantidad * l.precio; }, 0);
  }

  const detalle = carrito.querySelector('[data-detalle]');
  const nota = carrito.querySelector('[data-nota]');

  function cambiar(nombre, cuanto) {
    pedido[nombre] = Math.min(99, Math.max(0, (Number(pedido[nombre]) || 0) + cuanto));
    if (!pedido[nombre]) delete pedido[nombre];
    pintar();
  }

  function signo(texto, etiqueta, accion) {
    const b = document.createElement('button');
    b.type = 'button';
    b.textContent = texto;
    b.setAttribute('aria-label', etiqueta);
    b.addEventListener('click', accion);
    return b;
  }

  function pintar() {
    try {
      localStorage.setItem(CLAVE, JSON.stringify(pedido));
    } catch (e) {
      // Sin memoria del navegador, el pedido dura hasta cerrar la página.
    }
    const filas = lineas();
    carrito.hidden = filas.length === 0;
    cuerpo.classList.toggle('con-carrito', filas.length > 0);
    if (filas.length === 0) detalle.hidden = true;
    carrito.querySelector('[data-cantidad]').textContent = filas.reduce(function (n, l) { return n + l.cantidad; }, 0);
    carrito.querySelector('[data-total]').textContent = precio(total(filas));
    const lista = carrito.querySelector('[data-lista]');
    lista.textContent = '';
    filas.forEach(function (l) {
      const li = document.createElement('li');
      const nombre = document.createElement('span');
      nombre.textContent = l.cantidad + ' × ' + l.nombre + ' · ' + precio(l.cantidad * l.precio);
      li.append(nombre, signo('−', 'Quitar uno de ' + l.nombre, function () { cambiar(l.nombre, -1); }), signo('+', 'Agregar uno de ' + l.nombre, function () { cambiar(l.nombre, 1); }));
      lista.appendChild(li);
    });
  }

  productos.forEach(function (p) {
    const b = p.querySelector('[data-agregar]');
    if (b) b.addEventListener('click', function () { cambiar(dato(p, 'nombre'), 1); });
  });
  carrito.querySelector('[data-ver]').addEventListener('click', function () { detalle.hidden = !detalle.hidden; });
  carrito.querySelector('[data-vaciar]').addEventListener('click', function () { pedido = {}; pintar(); });
  carrito.querySelector('[data-pedir]').addEventListener('click', function () {
    const filas = lineas();
    const texto = filas.map(function (l) { return '• ' + l.cantidad + ' × ' + l.nombre + ': ' + precio(l.cantidad * l.precio); }).join('\n');
    escribir('Hola, quiero hacer este pedido:\n' + texto + '\nTotal: ' + precio(total(filas)), nota);
  });
  pintar();
})();
""".trimStart()
}

/** Qué falta por saber antes de pedirle una página a la IA. Se pregunta en el teléfono, sin gastar. */
object WebBrief {
    private val WEB = Regex("\\b(pagina|web|sitio|tienda|catalogo|portafolio|landing|productos?|servicios?|negocio|restaurante|carta|menu)\\b")
    /** Pide retocar algo concreto: ahí no falta nada por saber. */
    private val EDIT = Regex("\\b(mas grandes?|mas pequen[oa]s?|color(?:es)?|boton(?:es)?|titulo|letras?|fondo|cambi\\w+|quit\\w+|corrig\\w+|arregl\\w+|borr\\w+|muev\\w+|centr\\w+|debajo|encima|arriba|abajo|error(?:es)?)\\b")
    /** Una petición de crear algo, tan corta que el modelo tendría que inventarse casi todo. */
    fun thin(goal: String): Boolean { val g = goal.fold(); return g.length in 1..90 && WEB.containsMatchIn(g) && Regex("\\b(crea|crear|haz|hazme|hacer|quiero|necesito|pon|muestre|mostrar|anade|agrega|disena)\\b").containsMatchIn(g) && !Regex("\\d").containsMatchIn(g) && !EDIT.containsMatchIn(g) }
    fun join(goal: String, about: String, items: String, look: String, phone: String): String = buildString { append(goal.trim()); fun add(t: String, v: String) { if (v.isNotBlank()) append("\n").append(t).append(": ").append(v.trim().take(1_200)) }
        add("De qué trata", about); add("Productos o contenido, con precios", items); add("Colores o estilo", look); add("WhatsApp para pedidos", phone) }

    /** Lo que se le explica al modelo cuando el proyecto es una página. */
    fun guide(money: String, server: Boolean = false) = "Es un proyecto web: puede ser cualquier cosa que se abra en un navegador (sitio, juego, herramienta, panel, aplicación), y tiene que verse profesional. Haz lo que se pide, sin recortarlo a una plantilla. Piensa primero en un celular de 360 px: texto legible, botones de al menos 44 px, tarjetas, buen espaciado y nada que se salga a lo ancho. " +
        "Usa las variables de color de :root (--fondo, --tarjeta, --texto, --suave, --acento, --sobre, --borde) y las clases que ya existan (bloque, producto, boton, tarjeta…) antes de crear otras; cada sección de un sitio lleva data-bloque. El contenido y los productos van en el HTML, no en JavaScript, para poder editarlos con el dedo. " +
        "Quita del todo lo que quede de ejemplo de la plantilla y no venga al caso, también de su JavaScript y su CSS. Precios en $money salvo que el proyecto o la petición usen otra moneda. " +
        "No inventes reseñas, teléfonos, direcciones ni pagos: si falta un dato, deja un texto que diga qué escribir ahí y dilo en «pending». Un carrito no es un pedido enviado ni un pago. Imágenes locales, SVG, canvas o emojis. HTML en español y accesible (alt, label, un solo h1). " +
        "Internet: solo los sitios permitidos, por https, y la página tiene que avisar y seguir en pie si fallan. Las bibliotecas, desde cdn.jsdelivr.net o cdnjs.cloudflare.com con su versión exacta, si están permitidas; si no, sin biblioteca. Una clave nunca va en el HTML ni en el JavaScript de la página: cualquiera la vería. " +
        "Si falta un permiso, termina lo demás y escribe en «pending» exactamente «Necesita internet: sitio.com» o «Necesita clave: NOMBRE_CLAVE». No cambies permisos.json." + if (!server) "" else
        " Hay un servidor propio en servidor/: las rutas van en servidor/rutas.js, 'GET /api/x': async (p, c) => datos, con p.parametros, p.datos, c.web.json(url, { metodo, cabeceras, cuerpo }), c.clave('NOMBRE_CLAVE') y c.almacen.leer/guardar. Comprueba lo que llega y no devuelvas claves ni datos de otras personas. La página las pide con fetch('/api/x'). Por cada ruta añade ejemplos/api/x.json con una respuesta realista, que es la que enseña la vista previa; por cada dirección de internet, una en ejemplos/internet.json; y una prueba en pruebas/ con { pedir } = require('./ayuda.js')."
}
