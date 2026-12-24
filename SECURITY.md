# Seguridad

Lumbre es un proyecto personal en desarrollo, escrito casi por completo por una IA ([cómo se ha hecho](docs/como-se-hizo.md)).
**Ningún especialista en seguridad lo ha revisado.** Úsala sabiendo eso y ten copia de tus libros.

## Avisar de un problema
Si es algo que se pueda aprovechar para hacer daño, no publiques los detalles en un *issue*: usa **Security → Report a vulnerability** si aparece
en este repositorio o, si no, abre un *issue* que solo pida un contacto privado.
Es un proyecto de una persona: no hay plazos ni recompensas. Solo se corrige la última versión.

## Qué sale de tu dispositivo
No hay cuentas de Lumbre, servidores propios, anuncios ni estadísticas. La app solo se conecta a:

| A dónde | Cuándo |
| --- | --- |
| Tu nube (WebDAV o Google Drive) | Si la conectas |
| Wikcionario, Wikipedia y, si los pulsas, el traductor y el buscador de Google | Al buscar una palabra: se envía el texto elegido |
| Open Library | Solo si pides completar datos de un libro |
| Repositorios y webs de manga | Los que añadas tú. Lumbre no trae ninguno |
| AniList | Si enlazas tu cuenta |
| GitHub, para el motor Suwayomi y Java | En Windows y Linux, al estrenar la sección de manga |

## Qué permisos pide en Android
- **Acceso a todos los archivos:** para encontrar y ordenar los libros. Es un permiso muy amplio y se puede negar: los libros se añaden entonces a mano.
- **Ver las apps instaladas:** solo para localizar las extensiones que ya tengas en Mihon.
- **Conexiones sin cifrar (http):** permitidas porque algunas fuentes y servidores domésticos no ofrecen otra cosa. Con una nube, usa siempre `https`.

## Riesgos que conviene conocer
- **Las extensiones de manga son programas de otras personas y son el mayor riesgo.** En Android se ejecutan dentro de Lumbre y con sus mismos permisos, incluidos
  los archivos. Al instalarlas desde un repositorio se comprueba que la firma sea la suya, pero eso no dice que sean de fiar. Añade solo repositorios en los que confíes.
- **Contraseñas y sesiones** (nube, AniList) se guardan sin cifrar en la zona privada de la app. Otras apps no pueden leerla; alguien con el dispositivo
  desbloqueado y con *root*, sí. No van en las copias de seguridad ni en la sincronización. Usa una contraseña de aplicación, nunca la principal.
- **Copias de seguridad y datos en la nube** no van cifrados por Lumbre: quien pueda abrirlos verá tu catálogo, tus citas y tu progreso.
- **El PIN** de las categorías ocultas evita miradas. No cifra nada.
- **Archivos dañados o maliciosos:** los PDF, cómics comprimidos y DJVU los abren librerías ajenas, que pueden tener fallos.

## Qué protecciones hay
- Un libro no debe poder ejecutar código ni conectarse a internet: lo impiden la política de contenido y el bloqueo de red del visor.
- El motor de manga de Windows y Linux se descarga con versión y huella SHA-256 fijadas, solo escucha en `127.0.0.1` y usa una contraseña nueva cada vez.
- Lumbre no borra ni mueve los archivos de Mihon o Kotatsu, y no sobrescribe libros.
- La clave con la que se firman los APK no está en este repositorio.

## Comprobar un APK
Los que publique este proyecto llevarán esta firma. Con cualquier otra, no son suyos:

```
apksigner verify --print-certs Lumbre-*.apk
SHA-256: a9b22874edf73fb92cc528add2b384a4d5a88b675a22d2ef060d101a1364284f
```
Lo que compila GitHub en cada cambio sale sin esa firma: sirve para probar, no para actualizar una versión firmada.
