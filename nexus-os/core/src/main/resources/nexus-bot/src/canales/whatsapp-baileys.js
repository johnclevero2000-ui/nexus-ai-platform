'use strict';
// WhatsApp con Baileys: NO es oficial. WhatsApp puede bloquear el número. Usa uno que no sea el tuyo principal.
const path = require('node:path');
const { trozos } = require('../texto.js');
const { numeradas } = require('../respuestas.js');
const { medio, esperar, reloj, MAXIMO } = require('./enviar.js');

const cifras = (jid) => String(jid || '').split('@')[0].split(':')[0].replace(/\D/g, '');

/** El mensaje puede venir envuelto según cómo se envió. */
function abrirCapas(mensaje) {
  let m = mensaje || {};
  for (const capa of ['ephemeralMessage', 'viewOnceMessage', 'documentWithCaptionMessage']) if (m[capa] && m[capa].message) m = m[capa].message;
  return m;
}

function leerTexto(mensaje) {
  const m = abrirCapas(mensaje);
  return m.conversation || (m.extendedTextMessage || {}).text || (m.imageMessage || m.videoMessage || m.documentMessage || {}).caption || '';
}

/** Qué trae de multimedia, con su clave en WhatsApp. */
function multimedia(mensaje) {
  const m = abrirCapas(mensaje);
  const lista = [['foto', m.imageMessage], ['video', m.videoMessage], [m.audioMessage && m.audioMessage.ptt ? 'voz' : 'audio', m.audioMessage], ['sticker', m.stickerMessage], ['archivo', m.documentMessage]];
  return lista.find((x) => x[1]);
}

async function iniciar({ bot, entorno, almacen, raiz, senal, avisar, libreria, web }) {
  let b;
  try {
    b = libreria || (await import('@whiskeysockets/baileys'));
  } catch (e) {
    throw new Error('falta la biblioteca de WhatsApp. Ejecuta: npm install');
  }
  const { state, saveCreds } = await b.useMultiFileAuthState(path.join(raiz, 'sesion'));
  const nada = () => {};
  const registro = { level: 'silent', child() { return registro; }, trace: nada, debug: nada, info: nada, warn: nada, error: nada, fatal: nada };
  let espera = 3000;
  let actual = null;
  let pausa = Promise.resolve();

  /** Un mensaje cada vez y con una pausa: escribir en ráfaga es lo que más bloqueos causa. */
  function mandar(chat, respuestas, origen) {
    pausa = pausa.then(async () => {
      for (const r of respuestas) {
        if (senal.aborted || !actual) return;
        if (r.tipo === 'texto') for (const t of trozos(r.botones ? numeradas(r) : r.texto, 4000)) { await esperar(700 + Math.random() * 900, senal); await actual.sendMessage(chat, { text: t }); }
        else if (r.tipo === 'borrar' && origen) await actual.sendMessage(chat, { delete: origen }).catch(() => avisar('No pude borrar un mensaje: hazme administrador del grupo.'));
        else if (r.tipo === 'encuesta') await actual.sendMessage(chat, { poll: { name: r.pregunta, values: r.opciones, selectableCount: r.varias ? r.opciones.length : 1 } });
        else if (r.tipo === 'ubicacion') await actual.sendMessage(chat, { location: { degreesLatitude: r.lat, degreesLongitude: r.lon, name: r.nombre || undefined } });
        else if (r.tipo !== 'borrar') {
          const a = await medio(raiz, r, web);
          const forma = { foto: { image: a.datos, caption: r.pie, mimetype: a.mime }, video: { video: a.datos, caption: r.pie, mimetype: a.mime }, audio: { audio: a.datos, mimetype: a.mime }, voz: { audio: a.datos, ptt: true, mimetype: 'audio/ogg; codecs=opus' }, sticker: { sticker: a.datos }, archivo: { document: a.datos, fileName: a.nombre, caption: r.pie, mimetype: a.mime } };
          await esperar(700 + Math.random() * 900, senal);
          await actual.sendMessage(chat, forma[r.tipo]);
        }
      }
    }).catch((e) => avisar('No se pudo enviar: ' + e.message));
    return pausa;
  }

  const grupos = new Map();
  async function administra(chat, persona) {
    let g = grupos.get(chat);
    if (!g || Date.now() - g.at > 300000) {
      const d = await actual.groupMetadata(chat).catch(() => ({ participants: [] }));
      g = { at: Date.now(), jefes: new Set(d.participants.filter((p) => p.admin).flatMap((p) => [p.id, p.lid, p.phoneNumber].filter(Boolean).map(cifras))) };
      grupos.set(chat, g);
    }
    return g.jefes.has(cifras(persona));
  }

  /** Solo se descarga si tu función lo pide. */
  function adjuntoDe(mensaje, entero) {
    const uno = multimedia(mensaje);
    if (!uno) return undefined;
    const d = uno[1];
    return {
      tipo: uno[0], nombre: d.fileName || '', mime: d.mimetype || '', tamano: Number(d.fileLength || 0),
      async bajar() {
        if (Number(d.fileLength || 0) > MAXIMO) throw new Error('el archivo pesa más de 20 MB');
        return new Uint8Array(await b.downloadMediaMessage(entero, 'buffer', {}));
      },
    };
  }

  async function atender(m) {
    const k = m.key;
    if (!k || k.fromMe || !m.message || !k.remoteJid || k.remoteJid === 'status@broadcast' || k.remoteJid.endsWith('@newsletter')) return;
    const vistos = almacen.leer('whatsapp:vistos', []);
    if (vistos.includes(k.id)) return;
    almacen.guardar('whatsapp:vistos', vistos.concat(k.id).slice(-500), true);
    const grupo = k.remoteJid.endsWith('@g.us');
    // WhatsApp a veces da un identificador interno y deja el número aparte.
    const quien = grupo ? [k.participantAlt, k.participant] : [k.remoteJidAlt, k.remoteJid];
    const autor = quien.find((x) => x && !x.endsWith('@lid')) || quien.find(Boolean);
    const texto = leerTexto(m.message);
    const dentro = abrirCapas(m.message);
    const sitio = dentro.locationMessage;
    const nota = Object.values(dentro).map((x) => x && x.contextInfo).find((x) => x && x.quotedMessage);
    const respuestas = await bot.recibir({
      chat: k.remoteJid, autor: cifras(autor), nombre: m.pushName || '', texto, grupo, ahora: Date.now(),
      admin: grupo && ((bot.config.moderacion && bot.config.moderacion.activa) || texto.startsWith(bot.config.prefijo)) ? await administra(k.remoteJid, k.participant) : false,
      adjunto: adjuntoDe(m.message, m), ubicacion: sitio ? { lat: sitio.degreesLatitude, lon: sitio.degreesLongitude } : undefined,
      citado: nota ? { texto: leerTexto(nota.quotedMessage), adjunto: adjuntoDe(nota.quotedMessage, { key: { remoteJid: k.remoteJid, id: nota.stanzaId, participant: nota.participant }, message: nota.quotedMessage }) } : undefined,
    });
    await mandar(k.remoteJid, respuestas, k);
  }

  reloj(bot, mandar, senal, avisar, () => actual !== null);
  while (!senal.aborted) {
    const fin = await new Promise((listo) => {
      const s = b.makeWASocket({ auth: state, logger: registro, printQRInTerminal: false, markOnlineOnConnect: false, syncFullHistory: false });
      let pedido = false;
      const cerrar = (x) => { senal.removeEventListener('abort', alto); listo(x); };
      const alto = () => { try { s.end(undefined); } catch (e) { /* ya estaba cerrada */ } cerrar({ parar: true }); };
      senal.addEventListener('abort', alto, { once: true });
      s.ev.on('creds.update', saveCreds);
      s.ev.on('connection.update', async (u) => {
        if (u.qr && !pedido && !state.creds.registered) {
          pedido = true;
          try {
            const codigo = await s.requestPairingCode(cifras(entorno.NUMERO_DEL_BOT));
            avisar('Código para vincular: ' + codigo.slice(0, 4) + '-' + codigo.slice(4));
            avisar('En el WhatsApp del bot: Ajustes → Dispositivos vinculados → Vincular con número de teléfono.');
          } catch (e) {
            avisar('WhatsApp no dio el código: ' + e.message);
          }
        }
        if (u.connection === 'open') { actual = s; espera = 3000; avisar('Conectado a WhatsApp. Pulsa Ctrl + C para detenerlo.'); }
        if (u.connection === 'close') { actual = null; cerrar({ codigo: (((u.lastDisconnect || {}).error || {}).output || {}).statusCode }); }
      });
      s.ev.on('messages.upsert', async ({ messages, type }) => {
        if (type !== 'notify') return;
        for (const m of messages) await atender(m).catch((e) => avisar('Un mensaje no se pudo atender: ' + e.message));
      });
      s.ev.on('group-participants.update', async (g) => {
        if (g.action !== 'add') return;
        const nuevos = g.participants.map((p) => '@' + cifras(p.phoneNumber || p.id || p));
        await mandar(g.id, await bot.recibir({ chat: g.id, autor: '', grupo: true, nuevos, ahora: Date.now() }));
      });
    });
    if (fin.parar || senal.aborted) break;
    const c = b.DisconnectReason;
    if (fin.codigo === c.loggedOut) throw new Error('WhatsApp cerró la sesión. Borra la carpeta «sesion» y vuelve a vincular');
    if (fin.codigo === c.connectionReplaced) throw new Error('la sesión se abrió en otro sitio. No uses dos copias a la vez');
    if (fin.codigo === c.forbidden) throw new Error('WhatsApp rechazó este número. Puede estar bloqueado');
    if (fin.codigo !== c.restartRequired) { avisar('Conexión cerrada. Reintento en ' + Math.round(espera / 1000) + ' s.'); await esperar(espera, senal); espera = Math.min(120000, espera * 2); }
  }
  await pausa;
  return 0;
}

module.exports = { iniciar, leerTexto };
