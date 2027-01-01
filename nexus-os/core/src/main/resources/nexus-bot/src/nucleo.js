'use strict';
// El cerebro del bot. No sabe de Telegram ni de WhatsApp: recibe un mensaje y devuelve qué responder.
// Un mensaje es { chat, autor, nombre, texto, grupo, admin, nuevos, ahora }.
// Una respuesta es { tipo: 'texto', texto }, { tipo: 'archivo', ruta, pie } o { tipo: 'borrar' }.
const { limpio, contiene, rellenar } = require('./texto.js');
const comandos = require('./comandos/index.js').concat(require('./comandos/propios.js'));
const personalizada = require('./personalizada.js');

const HORA = 3600000;

function crearBot({ config, almacen, ia, administradores, permitidos }) {
  const jefes = new Set((administradores || []).map(String));
  const invitados = new Set((permitidos || []).map(String));
  const porNombre = new Map();
  for (const c of comandos) for (const n of [c.nombre].concat(c.alias || [])) porNombre.set(limpio(n), c);

  function respuestas(valor) {
    return (Array.isArray(valor) ? valor : [valor]).filter((x) => x !== undefined && x !== null && x !== '').map((x) => (typeof x === 'string' ? { tipo: 'texto', texto: x } : x));
  }

  /** «/precio café» → ['precio', 'café']. Telegram añade «@mibot» en los grupos. */
  function orden(texto) {
    const t = texto.trim();
    if (!t.startsWith(config.prefijo)) return null;
    const m = t.slice(config.prefijo.length).match(/^(\S+)\s*([\s\S]*)$/);
    return m ? [limpio(m[1].split('@')[0]), m[2].trim()] : null;
  }

  function cerrado(ahora) {
    const h = config.horario;
    if (!h || !h.activo) return false;
    const partes = new Intl.DateTimeFormat('en-US', { timeZone: h.zona, weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(new Date(ahora));
    const dato = (t) => partes.find((p) => p.type === t).value;
    const dia = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].indexOf(dato('weekday'));
    const hora = dato('hour') + ':' + dato('minute');
    return !h.dias.includes(dia) || hora < h.desde || hora >= h.hasta;
  }

  /** Solo avisa y borra el mensaje. Expulsar a alguien lo decide una persona. */
  function moderar(m) {
    const r = config.moderacion;
    if (!r || !r.activa || !m.grupo || m.admin) return null;
    const motivo = r.palabras.some((p) => contiene(m.texto, p)) ? 'una palabra no permitida' : r.enlaces && /(?:https?:\/\/|www\.|t\.me\/|wa\.me\/|chat\.whatsapp\.com\/)/i.test(m.texto) ? 'enlaces' : null;
    if (!motivo) return null;
    const clave = 'avisos:' + m.chat + ':' + m.autor;
    const n = almacen.leer(clave, 0) + 1;
    almacen.guardar(clave, n);
    return [{ tipo: 'borrar' }, { tipo: 'texto', texto: (m.nombre || 'Aviso') + ', aquí no se permiten ' + (motivo === 'enlaces' ? 'enlaces' : 'esas palabras') + '. Aviso ' + n + ' de ' + r.avisos + '.' + (n >= r.avisos ? ' Un administrador lo revisará.' : '') }];
  }

  async function recibir(mensaje) {
    const m = Object.assign({ grupo: false, admin: false, nombre: '', texto: '', ahora: Date.now() }, mensaje);
    m.chat = String(m.chat);
    m.autor = String(m.autor);
    const jefe = jefes.has(m.autor);
    if (config.soloAutorizados && !jefe && !invitados.has(m.autor) && !invitados.has(m.chat)) return [];
    const valores = { nombre: m.nombre || 'hola', bot: config.nombre, prefijo: config.prefijo };

    if (m.nuevos && m.nuevos.length) return config.bienvenidaGrupo ? respuestas(rellenar(config.bienvenidaGrupo, Object.assign({}, valores, { nombre: m.nuevos.join(', ') }))) : [];
    if (!m.texto.trim()) return [];
    const freno = moderar(Object.assign({}, m, { admin: m.admin || jefe }));
    if (freno) return freno;

    almacen.guardar('mensajes', almacen.leer('mensajes', 0) + 1);
    const contexto = { config, almacen, comandos, valores, responder: respuestas };
    const o = orden(m.texto);
    if (o) {
      const c = porNombre.get(o[0]);
      if (!c) return m.grupo ? [] : respuestas('No conozco «' + config.prefijo + o[0].slice(0, 30) + '». Escribe ' + config.prefijo + 'ayuda para ver lo que sé hacer.');
      if (c.soloAdmin && !jefe) return respuestas('Ese comando es solo para quien administra el bot.');
      return respuestas(await c.ejecutar(m, Object.assign({ args: o[1] }, contexto)));
    }
    // En un grupo solo se responde a comandos: lo demás es la conversación de la gente.
    if (m.grupo) return [];

    const salida = [];
    const visto = almacen.leer('visto:' + m.chat, 0);
    almacen.guardar('visto:' + m.chat, m.ahora);
    if (!visto && config.bienvenida) salida.push(...respuestas(rellenar(config.bienvenida, valores)));
    if (cerrado(m.ahora)) {
      const ultimo = almacen.leer('cerrado:' + m.chat, 0);
      if (m.ahora - ultimo < HORA) return salida;
      almacen.guardar('cerrado:' + m.chat, m.ahora);
      return salida.concat(respuestas(rellenar(config.horario.mensaje, valores)));
    }
    const propia = respuestas(await personalizada.responder(m, contexto));
    if (propia.length) return salida.concat(propia);
    const fija = (config.respuestas || []).find((r) => r.palabras.some((p) => contiene(m.texto, p)));
    if (fija) return salida.concat(respuestas(rellenar(fija.respuesta, valores)));
    if (ia) return salida.concat(respuestas(await ia.responder(m)));
    return salida.length ? salida : respuestas(rellenar(config.noEntiendo, valores));
  }

  /** Lo que toca enviar ahora. Se quita de la lista antes de devolverlo: un corte no lo manda dos veces. */
  function pendientes(ahora) {
    const todos = almacen.leer('recordatorios', []);
    const listos = todos.filter((r) => r.cuando <= ahora);
    if (!listos.length) return [];
    almacen.guardar('recordatorios', todos.filter((r) => r.cuando > ahora), true);
    return listos.map((r) => ({ chat: r.chat, respuestas: respuestas('⏰ ' + r.texto) }));
  }

  return { recibir, pendientes, config };
}

module.exports = { crearBot };
