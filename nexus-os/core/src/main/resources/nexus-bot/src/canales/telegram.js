'use strict';
// Telegram Bot API. Pregunta si hay mensajes: no hace falta dirección pública ni abrir puertos.
const { trozos } = require('../texto.js');
const { abrir, esperar, reloj } = require('./enviar.js');

async function iniciar({ bot, entorno, almacen, raiz, senal, avisar, pedir }) {
  const buscar = pedir || fetch;
  const servidor = entorno.TELEGRAM_SERVIDOR || 'https://api.telegram.org';

  /** Los errores se cuentan sin la dirección, porque lleva el token. */
  async function llamar(metodo, datos, paciencia) {
    for (let intento = 0; ; intento += 1) {
      let r;
      try {
        const cuerpo = datos instanceof FormData ? { body: datos } : { headers: { 'content-type': 'application/json' }, body: JSON.stringify(datos || {}) };
        r = await buscar(servidor + '/bot' + entorno.TELEGRAM_TOKEN + '/' + metodo, Object.assign({ method: 'POST', signal: AbortSignal.any([senal, AbortSignal.timeout(paciencia || 30000)]) }, cuerpo));
      } catch (e) {
        throw Object.assign(new Error('sin conexión con Telegram'), { red: true });
      }
      const x = await r.json().catch(() => ({ ok: false, error_code: r.status }));
      if (x.ok) return x.result;
      if (x.error_code === 429 && intento < 3) {
        await esperar((((x.parameters || {}).retry_after || 3) + 1) * 1000, senal);
        continue;
      }
      throw Object.assign(new Error('Telegram respondió ' + x.error_code + (x.description ? ': ' + x.description : '')), { codigo: x.error_code });
    }
  }

  async function mandar(chat, respuestas, origen) {
    for (const r of respuestas) {
      if (r.tipo === 'texto') for (const t of trozos(r.texto, 4000)) await llamar('sendMessage', { chat_id: chat, text: t });
      else if (r.tipo === 'borrar' && origen) await llamar('deleteMessage', { chat_id: chat, message_id: origen }).catch(() => avisar('No pude borrar un mensaje: hazme administrador del grupo.'));
      else if (r.tipo === 'archivo') {
        const a = abrir(raiz, r.ruta);
        const f = new FormData();
        f.set('chat_id', String(chat));
        if (r.pie) f.set('caption', r.pie);
        f.set('document', new Blob([a.datos]), a.nombre);
        await llamar('sendDocument', f, 120000);
      }
    }
  }

  const jefes = new Map();
  async function administra(chat, persona) {
    const clave = chat + ':' + persona;
    const visto = jefes.get(clave);
    if (visto && Date.now() - visto.at < 300000) return visto.si;
    const x = await llamar('getChatMember', { chat_id: chat, user_id: persona }).catch(() => ({}));
    const si = x.status === 'creator' || x.status === 'administrator';
    jefes.set(clave, { si, at: Date.now() });
    return si;
  }

  async function atender(msg) {
    const grupo = msg.chat.type !== 'private';
    const de = msg.from || {};
    const respuestas = await bot.recibir({
      chat: msg.chat.id, autor: de.id, nombre: de.first_name || '', texto: msg.text || msg.caption || '', grupo, ahora: Date.now(),
      admin: grupo && bot.config.moderacion && bot.config.moderacion.activa ? await administra(msg.chat.id, de.id) : false,
      nuevos: (msg.new_chat_members || []).filter((x) => !x.is_bot).map((x) => x.first_name),
    });
    await mandar(msg.chat.id, respuestas, msg.message_id);
  }

  const sinToken = (e) => e.codigo === 401 || e.codigo === 404;
  let espera = 2000;
  let yo = null;
  while (!yo && !senal.aborted) {
    try {
      yo = await llamar('getMe');
    } catch (e) {
      if (senal.aborted) return 0;
      if (sinToken(e)) throw new Error('Telegram no reconoce el token. Revisa TELEGRAM_TOKEN');
      avisar(e.message + '. Reintento en ' + espera / 1000 + ' s.');
      await esperar(espera, senal);
      espera = Math.min(60000, espera * 2);
    }
  }
  if (!yo) return 0;
  let conectado = true;
  avisar('Conectado como @' + yo.username + '. Pulsa Ctrl + C para detenerlo.');
  reloj(bot, mandar, senal, avisar, () => conectado);
  let siguiente = almacen.leer('telegram:siguiente', 0);
  espera = 2000;
  while (!senal.aborted) {
    let lote;
    try {
      lote = await llamar('getUpdates', { offset: siguiente, timeout: 25, allowed_updates: ['message'] }, 40000);
      espera = 2000;
      conectado = true;
    } catch (e) {
      if (senal.aborted) break;
      conectado = false;
      if (sinToken(e)) throw new Error('Telegram no reconoce el token. Revisa TELEGRAM_TOKEN');
      if (e.codigo === 409) throw new Error('hay otra copia de este bot en marcha, o un webhook activo');
      avisar(e.message + '. Reintento en ' + espera / 1000 + ' s.');
      await esperar(espera, senal);
      espera = Math.min(60000, espera * 2);
      continue;
    }
    for (const u of lote) {
      // Se apunta antes de responder: si algo falla, no se contesta dos veces.
      siguiente = u.update_id + 1;
      almacen.guardar('telegram:siguiente', siguiente, true);
      if (!u.message || (u.message.from && u.message.from.is_bot)) continue;
      try {
        await atender(u.message);
      } catch (e) {
        avisar('Un mensaje no se pudo atender: ' + e.message);
      }
    }
  }
  return 0;
}

module.exports = { iniciar };
