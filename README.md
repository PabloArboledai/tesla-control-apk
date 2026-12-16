# Tesla Control (vivo/Rappi + Honor/DiDi)
App propia: MediaProjection -> JPEG -> WebSocket local -> canvas en navegador Tesla.
Accesibilidad solo-gestos (toques manuales de Ruben), DevGate apaga dev options de verdad antes de abrir Rappi.
Sin GPS, sin auto-aceptar, sin leer contenido.

## Uso en el telefono
1. Instalar APK (Obtainium desde Releases firmadas, o adb install en sesion fisica).
2. Grant unico por ADB: `adb shell pm grant mx.inea.teslacontrol android.permission.WRITE_SECURE_SETTINGS`
3. Abrir app: boton 2 accesibilidad ON, boton 1 iniciar espejo (aceptar captura).
4. Tesla unido al hotspot del telefono, abrir la URL que muestra la app (incluye token).
5. Boton 3 / "Abrir Rappi" en Tesla: apaga dev/adb/wifi y abre Soy Rappi.

## Compilacion
GitHub Actions (JDK17 + Gradle 8.7), plantilla Voicebox. Firma estable: secrets
KEYSTORE_BASE64 / KEYSTORE_PASSWORD / KEY_PASSWORD en el repo (valores nunca en archivos).
Sin secret compila debug instalable para sesion fisica; Obtainium diario exige firma estable.

## Limites honestos
- JPEG 540px ~15fps v1: funciona en Drive sin HTTPS. H.264/WebCodecs fase 2 con HTTPS.
- Si Rappi/DiDi usa FLAG_SECURE, el espejo sale negro y la app lo avisa.
- Android 14+: consentimiento MediaProjection por sesion (un toque al arrancar turno).
