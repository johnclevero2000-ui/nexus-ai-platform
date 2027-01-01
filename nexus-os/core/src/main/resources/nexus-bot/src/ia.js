'use strict';
// Respuestas con inteligencia artificial, con la clave del bot y su propio límite. La clave de NEXUS no se usa aquí.

function crearIA({ config, entorno, almacen, pedir }) {
  const buscar = pedir || fetch;
  const url = String(entorno.IA_URL || '').replace(/\/+$/, '');
  if (!url.startsWith('https://')) throw new Error('IA_URL debe empezar por https://');

  function hoy(ahora) {
    return new Date(ahora).toISOString().slice(0, 10);
  }

  /** Cuenta la consulta antes de hacerla: si se corta, no se gasta de más por reintentar. Falso: se acabó el máximo de hoy. */
  function contar(ahora) {
    const dia = hoy(ahora);
    const uso = almacen.leer('ia:uso', { dia, n: 0 });
    const n = uso.dia === dia ? uso.n : 0;
    if (n >= config.maximoDiario) return false;
    almacen.guardar('ia:uso', { dia, n: n + 1 }, true);
    return true;
  }

  async function preguntar(mensajes, largo) {
    const r = await buscar(url + '/chat/completions', {
      method: 'POST',
      headers: { 'content-type': 'application/json', authorization: 'Bearer ' + entorno.IA_CLAVE },
      body: JSON.stringify({ model: entorno.IA_MODELO, messages: mensajes, max_tokens: largo }),
      signal: AbortSignal.timeout(45000),
    });
    if (!r.ok) throw new Error('la IA respondió ' + r.status);
    const texto = (((await r.json()).choices || [])[0] || {}).message;
    if (!texto || !texto.content) throw new Error('la IA no respondió nada');
    return texto.content;
  }

  /** Para tus funciones: una pregunta suelta, sin historial. Cuenta en el mismo máximo diario. */
  async function consultar(pregunta, instrucciones, ahora) {
    if (!contar(ahora)) throw new Error('se acabó el máximo de consultas a la IA de hoy');
    return preguntar([{ role: 'system', content: instrucciones || config.instrucciones }, { role: 'user', content: pregunta.slice(0, 6000) }], 800);
  }

  async function responder(m) {
    if (!contar(m.ahora)) return 'Hoy ya no puedo responder preguntas abiertas. Escríbenos mañana o usa los comandos.';
    const clave = 'ia:chat:' + m.chat;
    const historia = config.memoria ? almacen.leer(clave, []) : [];
    const mensajes = [{ role: 'system', content: config.instrucciones }].concat(historia, [{ role: 'user', content: m.texto.slice(0, 1500) }]);
    try {
      const texto = await preguntar(mensajes, 300);
      if (config.memoria) almacen.guardar(clave, mensajes.slice(1).concat([{ role: 'assistant', content: texto.slice(0, 1500) }]).slice(-8));
      return texto;
    } catch (e) {
      console.error('La IA no respondió: ' + e.message);
      return 'Ahora mismo no puedo responder a eso. Prueba en un rato.';
    }
  }

  return { responder, pedir: consultar };
}

module.exports = { crearIA };
