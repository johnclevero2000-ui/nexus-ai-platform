# Consumo de NEXUS CODE

## Límites de fábrica

| Límite | Valor | Se cambia en |
|---|---|---|
| CODE al mes | US$1.00 | CODE → Configuración |
| Por tarea | US$0.05 | CODE → Configuración |
| Pasos por tarea | 15 | CODE → Configuración |
| Intentos por el mismo error | 3 | CODE → Configuración |
| Contexto inicial | 6.000 tokens | CODE → Configuración |
| Todo NEXUS | el límite general diario y mensual | Consumo |

Antes de cada consulta se calcula su coste máximo. Si puede pasar cualquiera de los límites, no se envía. Un modelo sin precio publicado no se usa. Si el proveedor no informa el coste, aparece como «coste desconocido», no como gratis.

El límite por tarea se aplica al coste máximo posible, que suele ser mayor que el real. Con un modelo caro, US$0.05 puede alcanzar para una o dos consultas.

## Qué no gasta tokens

Crear con plantilla, editar, buscar, comparar, restaurar, revisar sintaxis, vista previa, JavaScript en el teléfono, Termux, GitHub, compilar, el índice, el mapa del proyecto y el diagnóstico.

## Contexto medido

Tokens enviados frente a los que ocuparía el proyecto entero:

| Proyecto | Enviado | Entero | Menos |
|---|---|---|---|
| Plantilla Android, 2 consultas | 3.304 | 5.172 | 36 % |
| 100 archivos de prueba | 4.949 | 28.987 | 83 % |
| 1.000 archivos de prueba | 4.955 | 297.188 | 98 % |
| NEXUS OS, 217 archivos | 5.903 | 797.452 | 99 % |

En un proyecto pequeño el ahorro es pequeño. La cuenta de tokens es una estimación hecha en el teléfono. No mide si ese contexto basta para resolver bien la tarea: eso depende del modelo y de la petición.

## GitHub Actions

En un repositorio público no gasta minutos. En uno privado se descuentan de los gratuitos de la cuenta. La APK de ejemplo tardó 108 segundos.
