# Conectar Google Drive

Google exige que cada app tenga sus propias credenciales. Se crean una vez y sirven para todos tus dispositivos.

1. Entra en <https://console.cloud.google.com/> con tu cuenta y crea un proyecto.
2. Activa **Google Drive API**: <https://console.cloud.google.com/apis/library/drive.googleapis.com>.
3. Abre <https://console.cloud.google.com/auth/overview> y completa los datos que pide (nombre de la app y tu correo).
   Elige público **Externo** y, en **Público → Usuarios de prueba**, añade tu propia cuenta.
4. En **Clientes → Crear cliente**, elige el tipo **TVs y dispositivos de entrada limitada**.
5. Copia el ID y el secreto o, si aparece la opción, descarga el **archivo JSON**. Hazlo en ese momento: puede que
   el secreto no se vuelva a mostrar.
6. En Lumbre: **Sincronización → Conectar Google Drive → Elegir el archivo JSON** (o pega el ID y el secreto).
7. Escribe en la página de Google el código que muestra la app.

Repite los pasos 6 y 7 en cada dispositivo, con las mismas credenciales. Guarda el archivo JSON como una contraseña.

## Si el acceso caduca cada 7 días
Ocurre mientras la app está «en pruebas» en Google. En **Público**, pulsa **Publicar la app**: el permiso que usa Lumbre no es
de los que Google considera delicados. Hay usuarios a los que ese botón les sale desactivado; en ese caso, cada semana aparecerá
**Renovar el acceso** en Sincronización, que solo pide escribir un código. No se pierde nada.

## Qué puede ver Lumbre
Pide solo el permiso `drive.file`: ve únicamente los archivos que ella misma crea, en la carpeta `Lumbre`.
Ocupan espacio de tu cuenta de Google, que se comparte con Gmail y Fotos.
