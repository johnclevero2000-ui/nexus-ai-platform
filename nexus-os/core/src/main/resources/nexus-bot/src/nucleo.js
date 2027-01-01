'use strict';
// El cerebro del bot. No sabe de Telegram ni de WhatsApp: recibe un mensaje y devuelve qué responder.
// Un mensaje es { chat, autor, nombre, texto, grupo, admin, nuevos, ahora, tipo, adjunto, ubicacion, citado, boton }.
//   adjunto: { tipo: 'foto' | 'video' | 'audio' | 'voz' | 'sticker' | 'archivo', nombre, mime, tamano, bajar() }
//   ubicacion: { lat, lon }. citado: el mensaje al que se responde, { texto, adjunto }.
// Las respuestas están en respuestas.js.
const { limpio, contiene, rellenar } = require('./texto.js');
const { respuestas } = require('./respuestas.js');
const avisos = require('./comandos/avisos.js');
const tareas = require('./tareas/index.js').concat(require('./tareas/propias.js'));
const comandos = require('./comandos/index.js').concat(require('./comandos/propios.js'), tareas.length ? [avisos] : []);
const personalizada = require('./personalizada.js');

const HORA = 3600000;
const DIA = 24 * HORA;

function sinPermiso() {
  throw new Error('este bot no tiene internet en esta prueba');
}

function crearBot({ config, almacen, ia, administradores, permitidos, web, clave, avisar, estricto }) {
  const jefes = new Set((administradores || []).map(String));
  const invitados = new Set((permitidos || []).map(String));
  const internet = web || { json: sinPermiso, texto: sinPermiso, datos: sinPermiso };
  const porNombre = new Map();
  for (const c of comandos) for (const n of [c.nombre].concat(c.alias || [])) if (!porNombre.has(limpio(n))) porNombre.set(limpio(n), c);

  /** «/precio café» → ['precio', 'café']. Telegram añade «@mibot» en los grupos. */
  function orden(texto) {
    const t = texto.trim();
    if (!t.startsWith(config.prefijo)) return null;
    const m = t.slice(config.prefijo.length).match(/^(\S+)\s*([\s\S]*)$/);
    return m ? [limpio(m[1].split('@')[0]), m[2].trim()] : null;
  }

  /** La hora en la zona del bot, no en la del teléfono. */
  function reloj(ahora) {
    const partes = new Intl.DateTimeFormat('en-US', { timeZone: config.horario && config.horario.zona ? config.horario.zona : 'America/Lima', year: 'numeric', month: '2-digit', day: '2-digit', weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(new Date(ahora));
    const dato = (t) => partes.find((p) => p.type === t).value;
    return { dia: ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].indexOf(dato('weekday')), hora: dato('hour') + ':' + dato('minute'), fecha: dato('year') + '-' + dato('month') + '-' + dato('day') };
  }

  function cerrado(ahora) {
    const h = config.horario;
    if (!h || !h.activo) return false;
    const r = reloj(ahora);
    return !h.dias.includes(r.dia) || r.hora < h.desde || r.hora >= h.hasta;
  }

  /** Solo avisa y borra el mensaje. Expulsar a alguien lo decide una persona. */
  function moderar(m) {
    const r = config.moderacion;
    if (!r || !r.activa || !m.grupo || m.admin) return null;
    const motivo = r.palabras.some((p) => contiene(m.texto, p)) ? 'una palabra no permitida' : r.enlaces && /(?:https?:\/\/|www\.|t\.me\/|wa\.me\/|chat\.whatsapp\.com\/)/i.test(m.texto) ? 'enlaces' : null;
    if (!motivo) return null;
    const avisado = 'avisos:' + m.chat + ':' + m.autor;
    const n = almacen.leer(avisado, 0) + 1;
    almacen.guardar(avisado, n);
    return [{ tipo: 'borrar' }, { tipo: 'texto', texto: (m.nombre || 'Aviso') + ', aquí no se permiten ' + (motivo === 'enlaces' ? 'enlaces' : 'esas palabras') + '. Aviso ' + n + ' de ' + r.avisos + '.' + (n >= r.avisos ? ' Un administrador lo revisará.' : '') }];
  }

  function suscritos(tarea) {
    return almacen.leer('suscritos:' + tarea, []);
  }

  /** Lo que puede usar cualquier función: memoria, internet aprobado, claves, IA, conversaciones por pasos y avisos. */
  function herramientas(m, comando, args) {
    const turno = 'espera:' + m.chat + ':' + m.autor;
    return {
      args: args || '', config, almacen, comandos, tareas, responder: respuestas, web: internet, reloj: () => reloj(m.ahora),
      valores: { nombre: m.nombre || 'hola', bot: config.nombre, prefijo: config.prefijo },
      clave(nombre) {
        const v = clave ? clave(nombre) : '';
        if (!v) throw new Error('falta ' + nombre + ' en el archivo .env');
        return v;
      },
      async ia(pregunta, instrucciones) {
        if (!ia || !ia.pedir) throw new Error('este bot no tiene activada la IA');
        return ia.pedir(String(pregunta), instrucciones ? String(instrucciones) : '', m.ahora);
      },
      /** El próximo mensaje de esta persona en este chat irá a la función «continuar» de este mismo comando. */
      esperar(minutos) {
        if (!comando) throw new Error('esperar() solo se usa dentro de un comando');
        almacen.guardar(turno, { comando: comando.nombre, hasta: m.ahora + (minutos || 30) * 60000 });
      },
      dejar() {
        almacen.guardar(turno, null);
      },
      suscrito: (tarea) => suscritos(tarea).includes(m.chat),
      suscribir(tarea, si) {
        const otros = suscritos(tarea).filter((x) => x !== m.chat);
        almacen.guardar('suscritos:' + tarea, si === false ? otros : otros.concat(m.chat), true);
      },
    };
  }

  /** Un fallo de una función no tumba el bot ni deja a la persona sin respuesta. En las pruebas sí se ve. */
  async function probar(f, que) {
    try {
      return respuestas(await f());
    } catch (e) {
      if (estricto) throw e;
      if (avisar) avisar('Falló ' + que + ': ' + e.message);
      return respuestas('Ahora mismo no pude hacer eso. Inténtalo en un rato.');
    }
  }

  async function atender(m) {
    const jefe = jefes.has(m.autor);
    if (config.soloAutorizados && !jefe && !invitados.has(m.autor) && !invitados.has(m.chat)) return [];
    const valores = { nombre: m.nombre || 'hola', bot: config.nombre, prefijo: config.prefijo };

    if (m.nuevos && m.nuevos.length) return config.bienvenidaGrupo ? respuestas(rellenar(config.bienvenidaGrupo, Object.assign({}, valores, { nombre: m.nuevos.join(', ') }))) : [];
    const algo = m.adjunto || m.ubicacion;
    if (!m.texto.trim() && !algo) return [];
    const freno = moderar(Object.assign({}, m, { admin: m.admin || jefe }));
    if (freno) return freno;

    // En los canales sin botones se responde con el número de la opción.
    const ofrecidas = almacen.leer('opciones:' + m.chat, null);
    if (config.canal !== 'telegram' && ofrecidas && /^\d{1,2}$/.test(m.texto.trim()) && ofrecidas[Number(m.texto) - 1]) m.texto = ofrecidas[Number(m.texto) - 1];
    almacen.guardar('mensajes', almacen.leer('mensajes', 0) + 1);

    const o = orden(m.texto);
    const turno = 'espera:' + m.chat + ':' + m.autor;
    if (o) {
      almacen.guardar(turno, null);
      const c = porNombre.get(o[0]);
      if (!c) return m.grupo ? [] : respuestas('No conozco «' + config.prefijo + o[0].slice(0, 30) + '». Escribe ' + config.prefijo + 'ayuda para ver lo que sé hacer.');
      if (c.soloAdmin && !jefe) return respuestas('Ese comando es solo para quien administra el bot.');
      return probar(() => c.ejecutar(m, herramientas(m, c, o[1])), config.prefijo + c.nombre);
    }

    const pendiente = almacen.leer(turno, null);
    if (pendiente) {
      almacen.guardar(turno, null);
      const c = porNombre.get(limpio(pendiente.comando));
      if (c && c.continuar && m.ahora <= pendiente.hasta) return probar(() => c.continuar(m, herramientas(m, c, m.texto.trim())), config.prefijo + c.nombre);
    }
    for (const c of comandos) {
      if (!c.escuchar || (m.grupo && !c.enGrupos)) continue;
      const r = await probar(() => c.escuchar(m, herramientas(m, c, m.texto.trim())), config.prefijo + c.nombre);
      if (r.length) return r;
    }
    // En un grupo solo se responde a comandos, salvo que tu función diga lo contrario: lo demás es la conversación de la gente.
    if (m.grupo) return personalizada.enGrupos ? probar(() => personalizada.responder(m, herramientas(m)), 'tu función') : [];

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
    const propia = await probar(() => personalizada.responder(m, herramientas(m)), 'tu función');
    if (propia.length) return salida.concat(propia);
    if (!m.texto.trim()) return salida;
    const fija = (config.respuestas || []).find((r) => r.palabras.some((p) => contiene(m.texto, p)));
    if (fija) return salida.concat(respuestas(rellenar(fija.respuesta, valores)));
    if (ia) return salida.concat(respuestas(await ia.responder(m)));
    return salida.length ? salida : respuestas(rellenar(config.noEntiendo, valores));
  }

  async function recibir(mensaje) {
    const m = Object.assign({ grupo: false, admin: false, nombre: '', texto: '', ahora: Date.now() }, mensaje);
    m.chat = String(m.chat);
    m.autor = String(m.autor);
    m.texto = String(m.texto || '');
    m.tipo = m.tipo || (m.adjunto ? m.adjunto.tipo : m.ubicacion ? 'ubicacion' : 'texto');
    const r = await atender(m);
    const ultima = r.filter((x) => x.botones).pop();
    if (r.some((x) => x.tipo !== 'borrar')) almacen.guardar('opciones:' + m.chat, ultima ? ultima.botones.map((b) => b.valor) : null);
    return r;
  }

  /** Lo que toca enviar ahora. Se quita de la lista antes de devolverlo: un corte no lo manda dos veces. */
  function pendientes(ahora) {
    const todos = almacen.leer('recordatorios', []);
    const listos = todos.filter((r) => r.cuando <= ahora);
    if (!listos.length) return [];
    almacen.guardar('recordatorios', todos.filter((r) => r.cuando > ahora), true);
    return listos.map((r) => ({ chat: r.chat, respuestas: respuestas('⏰ ' + r.texto) }));
  }

  /** ¿Le toca a esta tarea? «hora» es una vez al día; «cada», cada tantos minutos. Si el bot estuvo apagado, no se acumulan. */
  function toca(t, ahora) {
    const k = 'tarea:' + t.nombre;
    const antes = almacen.leer(k, null);
    if (t.cada) {
      const paso = Math.max(5, Number(t.cada)) * 60000;
      if (antes !== null && ahora - antes < paso) return false;
      almacen.guardar(k, ahora, true);
      return antes !== null;
    }
    const r = reloj(ahora);
    const hora = (config.tareas && config.tareas[t.nombre]) || t.hora || '08:00';
    if (r.hora < hora || antes === r.fecha) return false;
    almacen.guardar(k, r.fecha, true);
    // Más de dos horas tarde ya no es «a las 8»: se deja para mañana.
    const minutos = (x) => Number(x.slice(0, 2)) * 60 + Number(x.slice(3));
    return (!t.dias || t.dias.includes(r.dia)) && minutos(r.hora) - minutos(hora) <= 120;
  }

  /** Las tareas programadas. Solo escriben a los chats que las activaron. */
  async function programadas(ahora) {
    const salida = [];
    for (const t of tareas) {
      if (!toca(t, ahora)) continue;
      for (const chat of suscritos(t.nombre)) {
        const m = { chat, autor: chat, nombre: '', texto: '', grupo: false, admin: false, ahora, tipo: 'tarea' };
        try {
          const r = respuestas(await t.ejecutar(herramientas(m), chat));
          if (r.length) salida.push({ chat, respuestas: r });
        } catch (e) {
          if (estricto) throw e;
          if (avisar) avisar('Falló la tarea «' + t.nombre + '»: ' + e.message);
        }
      }
    }
    return salida;
  }

  return { recibir, pendientes, programadas, config };
}

module.exports = { crearBot, DIA };
