'use strict';
// Respuestas con inteligencia artificial, con la clave del bot y su propio límite. La clave de NEXUS no se usa aquí.

function crearIA({ config, entorno, almacen, pedir }) {
  const buscar = pedir || fetch;
  const url = String(entorno.IA_URL || '').replace(/\/+$/, '');
  if (!url.startsWith('https://')) throw new Error('IA_URL debe empezar por https://');

  function hoy(ahora) {
    return new Date(ahora).toISOString().slice(0, 10);
  }

  async function responder(m) {
    const dia = hoy(m.ahora);
    const uso = almacen.leer('ia:uso', { dia, n: 0 });
    const n = uso.dia === dia ? uso.n : 0;
    if (n >= config.maximoDiario) return 'Hoy ya no puedo responder preguntas abiertas. Escríbenos mañana o usa los comandos.';
    // Se cuenta antes de preguntar: si se corta, no se gasta de más por reintentar.
    almacen.guardar('ia:uso', { dia, n: n + 1 }, true);
    const clave = 'ia:chat:' + m.chat;
    const historia = config.memoria ? almacen.leer(clave, []) : [];
    const mensajes = [{ role: 'system', content: config.instrucciones }].concat(historia, [{ role: 'user', content: m.texto.slice(0, 1500) }]);
    try {
      const r = await buscar(url + '/chat/completions', {
        method: 'POST',
        headers: { 'content-type': 'application/json', authorization: 'Bearer ' + entorno.IA_CLAVE },
        body: JSON.stringify({ model: entorno.IA_MODELO, messages: mensajes, max_tokens: 300 }),
        signal: AbortSignal.timeout(45000),
      });
      if (!r.ok) throw new Error('estado ' + r.status);
      const texto = (((await r.json()).choices || [])[0] || {}).message;
      if (!texto || !texto.content) throw new Error('respuesta vacía');
      if (config.memoria) almacen.guardar(clave, mensajes.slice(1).concat([{ role: 'assistant', content: texto.content.slice(0, 1500) }]).slice(-8));
      return texto.content;
    } catch (e) {
      console.error('La IA no respondió: ' + e.message);
      return 'Ahora mismo no puedo responder a eso. Prueba en un rato.';
    }
  }

  return { responder };
}

module.exports = { crearIA };
