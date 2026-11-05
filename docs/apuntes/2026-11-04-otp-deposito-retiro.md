# 2026-11-04 · Código de un solo uso en depósitos y retiros

Rama `feat/ms06/fondos/otp-deposito-retiro` (desde `main`, que solo tenía el esqueleto). Tarea **AUD-218** (apoyo de Mateo en AUD-144, de Alejo). El lado de ms01 está en la rama `feat/ms01/identidad/otp-operaciones` (AUD-195). HU-33 · RF-35 · CU-22.

## Qué se hizo

- **Puerto `SegundoFactor`** (`otp/`). `solicitar(usuario, operacion, monto)` y `verificar(usuario, operacion, monto, codigo)`; `referencia(monto)` arma `USD:150.50`.
- **`Ms01SegundoFactor`.** RestClient hacia `POST /interno/usuarios/{id}/otp` y `…/otp/verificar` de ms01, con timeout (`MS01_TIMEOUT`). Traduce las respuestas:
  - 401 → `OtpRechazadoException` 401 con `intentosRestantes` si viene;
  - 403 o 404 → 403;
  - 429 → 429 con el `Retry-After`;
  - 400, 5xx o fallo de red → `IdentidadNoDisponibleException` (503).
- **`POST /fondos/otp`** (`FondosOtpControlador`): primer paso del depósito o el retiro. Por inf01 es `/api/fondos/otp`, ruta que ya existe en `acciones-ud.conf`.
- **Usuario desde inf01** (`ResolutorUsuario`): lee `X-Usuario-Id`, `X-Usuario-Roles` y `X-Usuario-Estado` (convención del backlog global). Si falta el id o no es válido: 401.
- **Errores RFC 9457** (`ManejadorErrores`), como ms01.
- **Primer contacto del repositorio** (§9):
  - Checkstyle y PMD (las reglas de ms01), `javac -Werror` y JaCoCo ≥ 80 % en `mvn verify`;
  - `Makefile` con `calidad`, `lint`, `pruebas` e `integracion`, y `calidad.yml`;
  - `docs/`, con `docs/pr/` en el `.gitignore`;
  - colección de Postman;
  - springdoc en `/docs/openapi.json` y `/docs/`.

## Decisiones

- **El frontend habla solo con ms06.** Pide el código en `POST /api/fondos/otp` y después lo manda en el depósito o el retiro. ms06 es quien pide y valida contra ms01, como dice el criterio de AUD-195.
- **El código se ata al monto.** La referencia es `USD:` más el monto con 2 decimales, y la misma se usa al pedir y al validar. Así un código pedido para retirar 100 no autoriza retirar 10 000. El DTO limita el monto a 2 decimales; `referencia` lanza `ArithmeticException` si llegara con más.
- **Solo un `INVERSIONISTA` ACTIVO mueve fondos.** Un restringido "consulta, pero no opera" (HU-07 CA3) y los internos no tienen cuenta en el bróker. ms06 lo revisa antes de llamar a ms01, que lo vuelve a revisar con el estado actual. El token puede traer un estado de hasta 15 min y la caché de inf01 30 s más.
- **El 404 de ms01 llega como 403:** un usuario con token válido que ms01 no conoce no debería existir, y responder distinto no le sirve al cliente.
- **No se escribieron los endpoints de depósito y retiro.** Son de AUD-144 (Alejo) y dependen del modelo (AUD-143) y de la transferencia de ms05 (AUD-194): las reglas de dinero las escribe y revisa Alejo (lo dice AUD-144). Se dejó el puerto listo y el orden de las llamadas en `contratos.md` y en el Javadoc de `SegundoFactor`:
  1. idempotencia;
  2. código;
  3. ms05;
  4. libro.
- **Con el código ya consumido, un reintento no vuelve a validarlo.** La llave de idempotencia se revisa primero: si la operación ya se hizo, devuelve el resultado guardado.

## Verificación

- `make calidad`: `javac -Werror`, Checkstyle y PMD sin hallazgos; **22 pruebas** en verde; **cobertura de líneas 98,7 %**. Las pruebas son:
  - `Ms01SegundoFactorTest`, con `MockRestServiceServer`: cuerpos exactos, cada código de ms01, `Retry-After` inválido, fallo de red y timeout real;
  - `FondosOtpControladorTest`;
  - `ResolutorUsuarioTest`.
- **Postman**, con ms06, ms01 de la rama del OTP (Postgres y Redis temporales) y ms08 en modo simulado: **17 peticiones, 19 aserciones, 0 fallas**. Recorre:
  - salud, OpenAPI y Swagger UI;
  - el registro y la activación de un inversionista en ms01;
  - en `/fondos/otp`: 401 sin cabeceras, 403 restringido, 403 administrador, 400 por monto, 400 por operación, 202 sin el código en la respuesta, 429 con `Retry-After` y 403 de un usuario que ms01 no conoce;
  - la validación en ms01 del código leído en ms08: con otro monto da 401, con `USD:150.50` (la referencia que armó ms06 desde `150.5`) da 204.
- Los códigos enviados no aparecen en los logs de ms06 ni de ms01 (búsqueda de los 22 códigos del buzón de ms08).
