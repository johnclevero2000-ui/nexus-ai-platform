'use strict';
// WhatsApp Business Cloud API, la oficial de Meta. Meta llama a este programa: necesita una dirección pública con https.
const http = require('node:http');
const crypto = require('node:crypto');
const { trozos } = require('../texto.js');
const { abrir, reloj } = require('./enviar.js');

const DIA = 24 * 3600000;

function firmaValida(cuerpo, firma, clave) {
  const esperada = Buffer.from('sha256=' + crypto.createHmac('sha256', clave).update(cuerpo).digest('hex'));
  const recibida = Buffer.from(String(firma || ''));
  return esperada.length === recibida.length && crypto.timingSafeEqual(esperada, recibida);
}

async function iniciar({ bot, entorno, almacen, raiz, senal, avisar, pedir }) {
  const buscar = pedir || fetch;
  const base = 'https://graph.facebook.com/' + (entorno.WHATSAPP_VERSION || 'v27.0') + '/' + entorno.WHATSAPP_NUMERO_ID;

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
      if (r.tipo === 'texto') for (const t of trozos(r.texto, 4000)) await llamar('/messages', { messaging_product: 'whatsapp', to: chat, type: 'text', text: { body: t } });
      else if (r.tipo === 'archivo') {
        const a = abrir(raiz, r.ruta);
        const f = new FormData();
        f.set('messaging_product', 'whatsapp');
        f.set('file', new Blob([a.datos], { type: tipo(a.nombre) }), a.nombre);
        const { id } = await llamar('/media', f);
        await llamar('/messages', { messaging_product: 'whatsapp', to: chat, type: 'document', document: { id, filename: a.nombre, caption: r.pie } });
      }
    }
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
        const texto = (m.text && m.text.body) || (m.button && m.button.text) || ((m.image || m.document || m.video || {}).caption) || '';
        try {
          await mandar(m.from, await bot.recibir({ chat: m.from, autor: m.from, nombre: persona && persona.profile ? persona.profile.name : '', texto, grupo: false, ahora: Date.now() }));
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

function tipo(nombre) {
  const t = { pdf: 'application/pdf', txt: 'text/plain', csv: 'text/csv', jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' };
  return t[nombre.split('.').pop().toLowerCase()] || 'application/octet-stream';
}

module.exports = { iniciar, firmaValida };
