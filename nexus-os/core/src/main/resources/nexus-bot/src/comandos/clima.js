'use strict';
// El tiempo con open-meteo.com: gratis para uso no comercial y sin clave. Enseña cómo usar internet desde un comando.
const ESTADOS = [[0, '☀️ despejado'], [3, '⛅ algo nublado'], [48, '🌫️ niebla'], [57, '🌦️ llovizna'], [67, '🌧️ lluvia'], [77, '🌨️ nieve'], [82, '🌧️ chubascos'], [86, '🌨️ nieve'], [99, '⛈️ tormenta']];
const estado = (n) => ESTADOS.find((x) => n <= x[0])[1];

async function pronostico(c, lugar) {
  const g = await c.web.json('https://geocoding-api.open-meteo.com/v1/search?count=1&language=es&name=' + encodeURIComponent(lugar));
  const s = (g.results || [])[0];
  if (!s) return 'No encontré «' + lugar.slice(0, 60) + '». Prueba con el nombre de la ciudad.';
  const t = await c.web.json('https://api.open-meteo.com/v1/forecast?latitude=' + s.latitude + '&longitude=' + s.longitude + '&current=temperature_2m,weather_code,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=2&timezone=auto');
  const d = t.daily;
  const dia = (i) => Math.round(d.temperature_2m_min[i]) + '° a ' + Math.round(d.temperature_2m_max[i]) + '°, lluvia ' + (d.precipitation_probability_max[i] || 0) + ' %';
  return s.name + (s.admin1 ? ', ' + s.admin1 : '') + '\nAhora: ' + Math.round(t.current.temperature_2m) + '°, ' + estado(t.current.weather_code) + ', viento ' + Math.round(t.current.wind_speed_10m) + ' km/h\nHoy: ' + dia(0) + '\nMañana: ' + dia(1);
}

module.exports = {
  nombre: 'clima',
  alias: ['tiempo'],
  uso: 'ciudad',
  descripcion: 'El tiempo de hoy y mañana',
  async ejecutar(m, c) {
    const guardada = c.almacen.leer('ciudad:' + m.chat, '');
    const lugar = c.args || guardada;
    if (!lugar) return 'Dime la ciudad: ' + c.config.prefijo + 'clima Arequipa';
    const r = await pronostico(c, lugar);
    if (c.args && !r.startsWith('No encontré')) c.almacen.guardar('ciudad:' + m.chat, c.args.slice(0, 60), true);
    return r;
  },
  pronostico,
};
