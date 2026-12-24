# Elegir y conectar una nube

Lumbre funciona con cualquier servicio que ofrezca **WebDAV** y con Google Drive. El catálogo, el progreso, las citas y las
portadas se sincronizan siempre y ocupan poco; los archivos de los libros solo se suben si tú lo pides.

## Koofr (recomendada: 10 GB gratis, sin tarjeta)
1. Crea una cuenta en <https://koofr.eu>.
2. En <https://app.koofr.net>, pulsa tu foto (arriba a la derecha) → **Preferences → Password**. Baja hasta **App passwords**,
   escribe `Lumbre` y pulsa **Generate**. La contraseña solo se muestra una vez; la de tu cuenta no sirve aquí.
3. En Lumbre: **Sincronización → Conectar Koofr**, con tu correo y esa contraseña.

Puedes generar una contraseña distinta para cada dispositivo. Tras varios intentos fallidos, Koofr bloquea el acceso una hora.

## InfiniCLOUD (20 GB gratis)
1. Crea una cuenta en <https://infini-cloud.net/en/>.
2. En **My Page**, activa **Apps Connection**: verás la dirección WebDAV, el usuario y la contraseña de aplicación.
3. Cópialos en **Sincronización → Otro WebDAV**.

## Otras
- **Nextcloud, ownCloud o un NAS:** la dirección WebDAV aparece en sus ajustes.
- **Google Drive:** [docs/google-drive.md](google-drive.md).

Conecta la misma cuenta en todos tus dispositivos.

## Pasar libros
En **Dispositivo y nube** (o en el menú de cada libro):
- **Guardar también en la nube:** los demás dispositivos podrán descargarlo.
- **Dejar solo en la nube:** libera espacio aquí. Se quita solo tras comprobar que llegó entero.
- **Descargar a este dispositivo** y **Dejar solo en este dispositivo:** el camino contrario.
- **Pedirlo a mi otro dispositivo:** para un libro que no está ni aquí ni en la nube. El dispositivo que lo tiene lo sube
  la próxima vez que se sincronice, y aquí se descarga solo.

En **Sincronización** puedes hacer que se suban todos los libros. Los capítulos de manga solo se suben si los eliges a mano.
