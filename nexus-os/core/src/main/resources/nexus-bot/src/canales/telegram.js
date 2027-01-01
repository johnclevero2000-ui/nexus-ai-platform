'use strict';
// Telegram Bot API. Pregunta si hay mensajes: no hace falta dirección pública ni abrir puertos.
const { trozos } = require('../texto.js');
const { medio, esperar, reloj, MAXIMO } = require('./enviar.js');

const METODOS = { foto: ['sendPhoto', 'photo'], video: ['sendVideo', 'video'], audio: ['sendAudio', 'audio'], voz: ['sendVoice', 'voice'], sticker: ['sendSticker', 'sticker'], archivo: ['sendDocument', 'document'] };

/** Dos botones por fila si son cortos; uno si no caben. */
function filas(botones) {
  const salida = [];
  for (const b of botones) {
    const uno = { text: b.texto.slice(0, 64), callback_data: b.valor };
    const ultima = salida[salida.length - 1];
    if (ultima && ultima.length < 2 && ultima[0].text.length <= 18 && uno.text.length <= 18) ultima.push(uno);
    else salida.push([uno]);
  }
  return salida;
}

async function iniciar({ bot, entorno, almacen, raiz, senal, avisar, pedir, web }) {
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
      if (r.tipo === 'texto') {
        const partes = trozos(r.texto, 4000);
        for (let i = 0; i < partes.length; i += 1) await llamar('sendMessage', Object.assign({ chat_id: chat, text: partes[i] }, r.botones && i === partes.length - 1 ? { reply_markup: { inline_keyboard: filas(r.botones) } } : {}));
      }
      else if (r.tipo === 'borrar' && origen) await llamar('deleteMessage', { chat_id: chat, message_id: origen }).catch(() => avisar('No pude borrar un mensaje: hazme administrador del grupo.'));
      else if (r.tipo === 'encuesta') await llamar('sendPoll', { chat_id: chat, question: r.pregunta, options: r.opciones.map((x) => ({ text: x })), allows_multiple_answers: r.varias });
      else if (r.tipo === 'ubicacion') await llamar(r.nombre ? 'sendVenue' : 'sendLocation', Object.assign({ chat_id: chat, latitude: r.lat, longitude: r.lon }, r.nombre ? { title: r.nombre, address: r.nombre } : {}));
      else if (METODOS[r.tipo]) {
        const a = await medio(raiz, r, web);
        const [metodo, campo] = METODOS[r.tipo];
        const f = new FormData();
        f.set('chat_id', String(chat));
        if (r.pie && r.tipo !== 'sticker') f.set('caption', String(r.pie).slice(0, 1024));
        f.set(campo, new Blob([a.datos], { type: a.mime }), a.nombre);
        await llamar(metodo, f, 120000);
      }
    }
  }

  /** La foto, el audio o el archivo que llega. Solo se descarga si tu función lo pide. */
  function adjuntoDe(msg) {
    const lista = [['foto', (msg.photo || []).slice(-1)[0]], ['video', msg.video || msg.video_note], ['audio', msg.audio], ['voz', msg.voice], ['sticker', msg.sticker], ['archivo', msg.document]];
    const uno = lista.find((x) => x[1]);
    if (!uno) return undefined;
    const d = uno[1];
    return {
      tipo: uno[0], nombre: d.file_name || '', mime: d.mime_type || (uno[0] === 'foto' ? 'image/jpeg' : ''), tamano: d.file_size || 0,
      async bajar() {
        if (d.file_size > MAXIMO) throw new Error('el archivo pesa más de 20 MB');
        const x = await llamar('getFile', { file_id: d.file_id });
        let r;
        try {
          r = await buscar(servidor + '/file/bot' + entorno.TELEGRAM_TOKEN + '/' + x.file_path, { signal: AbortSignal.any([senal, AbortSignal.timeout(120000)]) });
        } catch (e) {
          throw new Error('no se pudo descargar el archivo');
        }
        if (!r.ok) throw new Error('Telegram no dio el archivo: ' + r.status);
        return new Uint8Array(await r.arrayBuffer());
      },
    };
  }
  const textoDe = (msg) => msg.text || msg.caption || '';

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

  async function atender(msg, de, texto) {
    const grupo = msg.chat.type !== 'private';
    const respuestas = await bot.recibir({
      chat: msg.chat.id, autor: de.id, nombre: de.first_name || '', texto: texto === undefined ? textoDe(msg) : texto, grupo, ahora: Date.now(), boton: texto !== undefined,
      admin: grupo && ((bot.config.moderacion && bot.config.moderacion.activa) || (texto === undefined ? textoDe(msg) : texto).startsWith(bot.config.prefijo)) ? await administra(msg.chat.id, de.id) : false,
      adjunto: texto === undefined ? adjuntoDe(msg) : undefined, ubicacion: texto === undefined && msg.location ? { lat: msg.location.latitude, lon: msg.location.longitude } : undefined,
      citado: texto === undefined && msg.reply_to_message ? { texto: textoDe(msg.reply_to_message), adjunto: adjuntoDe(msg.reply_to_message) } : undefined,
      nuevos: (msg.new_chat_members || []).filter((x) => !x.is_bot).map((x) => x.first_name),
    });
    await mandar(msg.chat.id, respuestas, texto === undefined ? msg.message_id : undefined);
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
      lote = await llamar('getUpdates', { offset: siguiente, timeout: 25, allowed_updates: ['message', 'callback_query'] }, 40000);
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
      const pulsado = u.callback_query;
      if (!pulsado && (!u.message || (u.message.from && u.message.from.is_bot))) continue;
      try {
        if (pulsado) {
          // Sin esto, el botón se queda girando en la pantalla de quien lo pulsó.
          await llamar('answerCallbackQuery', { callback_query_id: pulsado.id }).catch(() => {});
          if (pulsado.message && pulsado.message.chat && pulsado.data) await atender(pulsado.message, pulsado.from, pulsado.data);
        } else await atender(u.message, u.message.from || {});
      } catch (e) {
        avisar('Un mensaje no se pudo atender: ' + e.message);
      }
    }
  }
  return 0;
}

module.exports = { iniciar };
