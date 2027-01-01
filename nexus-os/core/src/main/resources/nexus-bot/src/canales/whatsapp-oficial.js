'use strict';
// WhatsApp Business Cloud API, la oficial de Meta. Meta llama a este programa: necesita una dirección pública con https.
const http = require('node:http');
const crypto = require('node:crypto');
const { trozos } = require('../texto.js');
const { numeradas } = require('../respuestas.js');
const { medio, reloj, MAXIMO } = require('./enviar.js');

const DIA = 24 * 3600000;

function firmaValida(cuerpo, firma, clave) {
  const esperada = Buffer.from('sha256=' + crypto.createHmac('sha256', clave).update(cuerpo).digest('hex'));
  const recibida = Buffer.from(String(firma || ''));
  return esperada.length === recibida.length && crypto.timingSafeEqual(esperada, recibida);
}

const CLASES = { foto: 'image', video: 'video', audio: 'audio', voz: 'audio', sticker: 'sticker', archivo: 'document' };

/** Meta admite 3 botones de 20 letras, o una lista de 10 filas de 24. Lo que no cabe se envía numerado. */
function interactivo(r, texto) {
  const b = r.botones;
  if (texto.length > 1000) return null;
  if (b.length <= 3 && b.every((x) => x.texto.length <= 20)) return { type: 'button', body: { text: texto }, action: { buttons: b.map((x) => ({ type: 'reply', reply: { id: x.valor, title: x.texto } })) } };
  if (b.length <= 10 && b.every((x) => x.texto.length <= 24)) return { type: 'list', body: { text: texto }, action: { button: 'Ver opciones', sections: [{ rows: b.map((x) => ({ id: x.valor, title: x.texto })) }] } };
  return null;
}

async function iniciar({ bot, entorno, almacen, raiz, senal, avisar, pedir, web }) {
  const buscar = pedir || fetch;
  const meta = 'https://graph.facebook.com/' + (entorno.WHATSAPP_VERSION || 'v27.0') + '/';
  const base = meta + entorno.WHATSAPP_NUMERO_ID;

  async function llamar(ruta, cuerpo) {
    const forma = cuerpo instanceof FormData;
    const r = await buscar(base + ruta, { method: 'POST', headers: Object.assign({ authorization: 'Bearer ' + entorno.WHATSAPP_TOKEN }, forma ? {} : { 'content-type': 'application/json' }), body: forma ? cuerpo : JSON.stringify(cuerpo), signal: AbortSignal.timeout(60000) });
    const x = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error('WhatsApp respondió ' + r.status + (x.error ? ': ' + x.error.message : ''));
    return x;
  }

  async function mandar(chat, respuestas) {
    // Meta solo deja escribir libremente durante las 24 horas que siguen al último mensaje de la persona.
    if (Date.now() - almacen.leer('ultimo:' + chat, 0) > DIA) throw new Error('pasaron más de 24 horas desde su último mensaje');
    for (const r of respuestas) {
      const botones = r.botones && interactivo(r, r.texto);
      if (botones) await llamar('/messages', { messaging_product: 'whatsapp', to: chat, type: 'interactive', interactive: botones });
      else if (r.tipo === 'texto' || r.tipo === 'encuesta') for (const t of trozos(r.botones || r.tipo === 'encuesta' ? numeradas(r) : r.texto, 4000)) await llamar('/messages', { messaging_product: 'whatsapp', to: chat, type: 'text', text: { body: t } });
      else if (r.tipo === 'ubicacion') await llamar('/messages', { messaging_product: 'whatsapp', to: chat, type: 'location', location: { latitude: r.lat, longitude: r.lon, name: r.nombre || undefined } });
      else if (CLASES[r.tipo]) {
        const a = await medio(raiz, r, web);
        const clase = CLASES[r.tipo];
        const f = new FormData();
        f.set('messaging_product', 'whatsapp');
        f.set('file', new Blob([a.datos], { type: a.mime }), a.nombre);
        const { id } = await llamar('/media', f);
        await llamar('/messages', { messaging_product: 'whatsapp', to: chat, type: clase, [clase]: Object.assign({ id }, clase === 'document' ? { filename: a.nombre } : {}, r.pie && clase !== 'audio' && clase !== 'sticker' ? { caption: r.pie } : {}) });
      }
    }
  }

  /** Solo se descarga si tu función lo pide. Meta da una dirección temporal y exige la misma clave. */
  function adjuntoDe(m) {
    const uno = [['foto', m.image], ['video', m.video], [m.audio && m.audio.voice ? 'voz' : 'audio', m.audio], ['sticker', m.sticker], ['archivo', m.document]].find((x) => x[1]);
    if (!uno) return undefined;
    const clave = { authorization: 'Bearer ' + entorno.WHATSAPP_TOKEN };
    return {
      tipo: uno[0], nombre: uno[1].filename || '', mime: uno[1].mime_type || '', tamano: 0,
      async bajar() {
        const x = await (await buscar(meta + uno[1].id, { headers: clave, signal: AbortSignal.timeout(30000) })).json();
        const u = new URL(x.url || 'about:blank');
        if (u.protocol !== 'https:' || !/(^|\.)(fbsbx\.com|facebook\.com|fbcdn\.net|whatsapp\.net)$/.test(u.hostname)) throw new Error('Meta no dio el archivo');
        if (Number(x.file_size) > MAXIMO) throw new Error('el archivo pesa más de 20 MB');
        const r = await buscar(u.href, { headers: clave, signal: AbortSignal.timeout(120000) });
        if (!r.ok) throw new Error('Meta no dio el archivo: ' + r.status);
        return new Uint8Array(await r.arrayBuffer());
      },
    };
  }

  async function atender(datos) {
    for (const e of datos.entry || []) for (const c of e.changes || []) {
      const v = c.value || {};
      if (!v.messages || (v.metadata && String(v.metadata.phone_number_id) !== String(entorno.WHATSAPP_NUMERO_ID))) continue;
      for (const m of v.messages) {
        // Meta repite un aviso si cree que no llegó.
        const vistos = almacen.leer('whatsapp:vistos', []);
        if (vistos.includes(m.id)) continue;
        almacen.guardar('whatsapp:vistos', vistos.concat(m.id).slice(-500), true);
        almacen.guardar('ultimo:' + m.from, Date.now());
        const persona = (v.contacts || []).find((x) => x.wa_id === m.from);
        const elegido = m.interactive && (m.interactive.button_reply || m.interactive.list_reply);
        const texto = (elegido && elegido.id) || (m.text && m.text.body) || (m.button && m.button.text) || ((m.image || m.document || m.video || {}).caption) || '';
        try {
          await mandar(m.from, await bot.recibir({ chat: m.from, autor: m.from, nombre: persona && persona.profile ? persona.profile.name : '', texto, grupo: false, ahora: Date.now(), boton: Boolean(elegido), adjunto: adjuntoDe(m), ubicacion: m.location ? { lat: m.location.latitude, lon: m.location.longitude } : undefined }));
        } catch (x) {
          avisar('Un mensaje no se pudo atender: ' + x.message);
        }
      }
    }
  }

  let cola = Promise.resolve();
  const servidor = http.createServer((pet, res) => {
    const u = new URL(pet.url, 'http://local');
    const fin = (codigo, texto) => { res.writeHead(codigo, { 'content-type': 'text/plain' }); res.end(texto || ''); };
    if (u.pathname !== '/webhook') return fin(404);
    if (pet.method === 'GET') return u.searchParams.get('hub.mode') === 'subscribe' && u.searchParams.get('hub.verify_token') === entorno.WHATSAPP_VERIFICACION ? fin(200, u.searchParams.get('hub.challenge')) : fin(403);
    if (pet.method !== 'POST') return fin(405);
    const partes = [];
    let peso = 0;
    pet.on('data', (d) => { peso += d.length; if (peso > 1048576) { fin(413); pet.destroy(); } else partes.push(d); });
    pet.on('end', () => {
      if (peso > 1048576) return;
      const cuerpo = Buffer.concat(partes);
      if (!firmaValida(cuerpo, pet.headers['x-hub-signature-256'], entorno.WHATSAPP_CLAVE_APP)) return fin(401);
      let datos;
      try { datos = JSON.parse(cuerpo.toString('utf8')); } catch (e) { return fin(400); }
      fin(200, 'ok');
      cola = cola.then(() => atender(datos)).catch((e) => avisar('Error al atender: ' + e.message));
    });
  });
  const puerto = Number(entorno.PUERTO || 3000);
  await new Promise((listo, mal) => { servidor.once('error', mal); servidor.listen(puerto, entorno.DIRECCION || '127.0.0.1', listo); });
  avisar('Escuchando en el puerto ' + servidor.address().port + ', ruta /webhook. Meta necesita llegar aquí por https.');
  reloj(bot, mandar, senal, avisar, () => true);
  await new Promise((listo) => senal.addEventListener('abort', listo, { once: true }));
  servidor.close();
  servidor.closeAllConnections();
  return 0;
}

module.exports = { iniciar, firmaValida };
