# Scratch Lab (rama `diseno/lab`)

Prueba de diseño, aparte de la app de siempre. Se instala como **Scratch Lab** (paquete `dev.scratchwheel.lab`), así conviven las dos en el móvil.
En Android Studio: *Build Variants* → **labDebug**. Usa el mismo código que el sabor personal (japonés, Glyph, Spotify…).

## De dónde salen las ideas
Skills de diseño revisadas el 1-12-2026:
- **frontend-design** (Anthropic): elegir una dirección y gastar la audacia en un solo sitio; evitar los «tics» de diseño genérico: etiquetas en MAYÚSCULAS con espaciado, textos unidos con «·», letra mono para etiquetas pequeñas, todo dentro de tarjetas iguales.
- **app-ui-design** (majiayu000/claude-arsenal): escala de texto clara, objetivos de toque de 48 dp, navegación principal abajo al alcance del pulgar, contraste AA.
- **material-design** y **ui-review** (sickn33/agentic-awesome-skills): rejilla de 8 dp, revisar tokens, tamaños mínimos de texto (≥ 12).

## Dirección: «Nothing refinado»
- **Lo que se queda:** los puntos (logo SCRATCH, cifra grande del inicio, iconos), la rueda, el acento y el cristal.
- **La audacia en un sitio:** el logo de puntos solo en el inicio; en el resto, títulos en texto grande (26–28 sp).
- **Texto:** frases en minúscula («Tu música», «Escuchado hace poco», «8 canciones, 2 álbumes»), secciones de 19 sp, subtítulos de 12–13 sp en sans. La mono queda para tiempos y duraciones.
- **Menos tarjetas:** la biblioteca va sin tarjeta alrededor; los datos del artista y del álbum, sin cajitas; los accesos del inicio, en una sola superficie de 4 columnas.
- **Navegación abajo:** una sola pieza con lo que suena y **Inicio · Biblioteca · Buscar · Ajustes**. La fila de chips solo sale en Biblioteca (Canciones, Favoritas, Recientes, Top, listas y carpetas).
- **Chips:** sans de 14 sp sin espaciado.

## Qué pantallas cambian
Inicio, biblioteca (MainActivity), Artistas, Artista, Álbum, Música (álbumes, singles y todas) y la mini-barra. La pantalla del scratch, el modo DJ, Ajustes y la bienvenida no se tocan (solo heredan los chips nuevos).

## Segunda pasada (toda la app)
- `Lucent.soft()` pasa las etiquetas en MAYÚSCULAS a frase normal al mostrarlas (respeta siglas como DJ, BPM, EQ y nombres como Android Auto o ListenBrainz), así no hay que reescribir cada texto ni sus traducciones. Lo usan chips, botones, menús (`DotMenu`), diálogos (`DotDialog`), Ajustes, la pantalla del scratch, la cola, las estadísticas y la bienvenida.
- Títulos de pantalla en texto grande (`th.pageTitle`) en Ajustes, Cola, Estadísticas y la bienvenida; el logo de puntos queda en el inicio y en la pantalla del scratch.
- Ajustes: títulos de sección de 19 sp en vez de etiquetas mono. Cola: sin tarjeta alrededor.
- Pantalla del scratch: mismo orden; título y artista en tamaño normal (sin mayúsculas), pads del modo DJ en sans. Las cifras (BPM, tono, tiempos) siguen en mono.
- **Bordes concéntricos:** las tarjetas con carátula usan `Lucent.R_CARD = 24` (radio de la carátula 14 + relleno 10), así el borde de la tarjeta sigue al de la imagen. La barra de abajo pasa a radio 28 con la carátula a 16.
