-- ms06 · bd_portafolio (db01). Libro contable del usuario en 3FN (S4-01).
-- Modelo: docs/EntidadRelación/ms06-PortafolioFondos/persistencia.md del proyecto.
-- Única desnormalización controlada: disponible/reservado en cuenta_saldo y
-- cantidad/cantidad_reservada en posicion, para bloquear la fila (SELECT ... FOR UPDATE)
-- y evitar el doble gasto. Se reconstruyen desde movimiento y reserva.

-- ---------- Catálogos (tablas de códigos)
CREATE TABLE estado_reserva (
    codigo      VARCHAR(30)  PRIMARY KEY,
    descripcion VARCHAR(120) NOT NULL
);
INSERT INTO estado_reserva (codigo, descripcion) VALUES
    ('ACTIVA', 'Reserva vigente: la orden aún puede ejecutarse'),
    ('CONSUMIDA', 'La orden se ejecutó (total o parcialmente) y el sobrante se liberó'),
    ('LIBERADA', 'La orden se rechazó o canceló sin ejecutar nada (compensación)');

CREATE TABLE tipo_reserva (
    codigo      VARCHAR(30)  PRIMARY KEY,
    descripcion VARCHAR(120) NOT NULL
);
INSERT INTO tipo_reserva (codigo, descripcion) VALUES
    ('FONDOS', 'Saldo reservado para una compra'),
    ('ACCIONES', 'Acciones reservadas para una venta');

CREATE TABLE tipo_movimiento (
    codigo      VARCHAR(30)  PRIMARY KEY,
    descripcion VARCHAR(120) NOT NULL,
    signo       SMALLINT     NOT NULL CHECK (signo IN (-1, 1))
);
INSERT INTO tipo_movimiento (codigo, descripcion, signo) VALUES
    ('DEPOSITO', 'Depósito de fondos', 1),
    ('RETIRO', 'Retiro de fondos', -1),
    ('COMPRA', 'Compra de acciones (valor más comisión)', -1),
    ('VENTA', 'Venta de acciones (valor menos comisión)', 1);

-- ---------- Saldo y posiciones
CREATE TABLE cuenta_saldo (
    usuario_id     UUID          PRIMARY KEY,
    moneda         VARCHAR(3)    NOT NULL DEFAULT 'USD',
    disponible     NUMERIC(18,2) NOT NULL DEFAULT 0,
    reservado      NUMERIC(18,2) NOT NULL DEFAULT 0 CHECK (reservado >= 0),
    version        INTEGER       NOT NULL DEFAULT 0,
    actualizada_en TIMESTAMPTZ   NOT NULL
);

CREATE TABLE posicion (
    usuario_id         UUID          NOT NULL REFERENCES cuenta_saldo (usuario_id),
    ticker             VARCHAR(12)   NOT NULL,
    mercado_codigo     VARCHAR(10)   NOT NULL,
    cantidad           NUMERIC(18,6) NOT NULL CHECK (cantidad >= 0),
    cantidad_reservada NUMERIC(18,6) NOT NULL DEFAULT 0
        CHECK (cantidad_reservada >= 0 AND cantidad_reservada <= cantidad),
    costo_promedio     NUMERIC(18,4) NOT NULL CHECK (costo_promedio >= 0),
    actualizada_en     TIMESTAMPTZ   NOT NULL,
    PRIMARY KEY (usuario_id, ticker)
);

-- ---------- Reservas de la saga (una por orden)
CREATE TABLE reserva (
    id             UUID          PRIMARY KEY,
    orden_id       UUID          NOT NULL UNIQUE,
    usuario_id     UUID          NOT NULL REFERENCES cuenta_saldo (usuario_id),
    tipo           VARCHAR(30)   NOT NULL REFERENCES tipo_reserva (codigo),
    -- FONDOS: monto reservado; ACCIONES: ticker y cantidad reservados.
    monto          NUMERIC(18,2),
    ticker         VARCHAR(12),
    cantidad       NUMERIC(18,6),
    -- Lo que queda por liquidar: baja con cada ejecución parcial y el sobrante se libera al cerrar.
    pendiente      NUMERIC(18,6) NOT NULL CHECK (pendiente >= 0),
    estado         VARCHAR(30)   NOT NULL REFERENCES estado_reserva (codigo),
    creada_en      TIMESTAMPTZ   NOT NULL,
    cerrada_en     TIMESTAMPTZ,
    CONSTRAINT ck_reserva_tipo CHECK (
        (tipo = 'FONDOS' AND monto IS NOT NULL AND monto > 0)
        OR (tipo = 'ACCIONES' AND ticker IS NOT NULL AND cantidad IS NOT NULL AND cantidad > 0))
);
CREATE INDEX ix_reserva_usuario ON reserva (usuario_id, estado);

-- ---------- Libro de movimientos (solo INSERT)
CREATE TABLE movimiento (
    id          UUID          PRIMARY KEY,
    usuario_id  UUID          NOT NULL REFERENCES cuenta_saldo (usuario_id),
    tipo        VARCHAR(30)   NOT NULL REFERENCES tipo_movimiento (codigo),
    orden_id    UUID,
    reserva_id  UUID          REFERENCES reserva (id),
    -- Con signo: lo que el movimiento sumó o restó al saldo total.
    monto       NUMERIC(18,2) NOT NULL,
    ticker      VARCHAR(12),
    cantidad    NUMERIC(18,6),
    precio      NUMERIC(18,4),
    -- Identificador externo para no aplicar dos veces la misma ejecución (ms05) o el mismo depósito.
    referencia  VARCHAR(120)  UNIQUE,
    ocurrido_en TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_movimiento_usuario ON movimiento (usuario_id, ocurrido_en DESC);

CREATE OR REPLACE FUNCTION rechazar_cambios_libro()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'El libro de movimientos es append-only';
END;
$$;

CREATE TRIGGER trg_movimiento_append_only
BEFORE UPDATE OR DELETE ON movimiento
FOR EACH ROW
EXECUTE FUNCTION rechazar_cambios_libro();

-- ---------- Comisiones (S4-03): parámetros con vigencia y desglose congelado por movimiento
CREATE TABLE parametro_comision (
    mercado_codigo VARCHAR(10)  NOT NULL,
    vigente_desde  TIMESTAMPTZ  NOT NULL,
    porcentaje     NUMERIC(5,2) NOT NULL CHECK (porcentaje >= 0 AND porcentaje <= 100),
    PRIMARY KEY (mercado_codigo, vigente_desde)
);
-- '*' es el valor por defecto de cualquier mercado sin parámetro propio (2 %).
INSERT INTO parametro_comision (mercado_codigo, vigente_desde, porcentaje) VALUES
    ('*', TIMESTAMPTZ '2026-01-01 00:00:00+00', 2.00);

CREATE TABLE parametro_division (
    vigente_desde     TIMESTAMPTZ  PRIMARY KEY,
    pct_acciones_ud   NUMERIC(5,2) NOT NULL,
    pct_comisionista  NUMERIC(5,2) NOT NULL,
    CONSTRAINT ck_division_suma CHECK (pct_acciones_ud + pct_comisionista = 100)
);
INSERT INTO parametro_division (vigente_desde, pct_acciones_ud, pct_comisionista) VALUES
    (TIMESTAMPTZ '2026-01-01 00:00:00+00', 60.00, 40.00);

CREATE TABLE liquidacion_comisionista (
    id              UUID          PRIMARY KEY,
    comisionista_id UUID          NOT NULL,
    periodo_desde   DATE          NOT NULL,
    periodo_hasta   DATE          NOT NULL,
    total           NUMERIC(18,2) NOT NULL,
    liquidada_en    TIMESTAMPTZ   NOT NULL
);

CREATE TABLE comision (
    movimiento_id      UUID          PRIMARY KEY REFERENCES movimiento (id),
    base               NUMERIC(18,2) NOT NULL,
    porcentaje         NUMERIC(5,2)  NOT NULL,
    total              NUMERIC(18,2) NOT NULL,
    parte_acciones_ud  NUMERIC(18,2) NOT NULL,
    parte_comisionista NUMERIC(18,2) NOT NULL,
    comisionista_id    UUID,
    liquidacion_id     UUID          REFERENCES liquidacion_comisionista (id),
    CONSTRAINT ck_comision_partes CHECK (parte_acciones_ud + parte_comisionista = total)
);

CREATE TABLE pyg_realizada (
    movimiento_id UUID          PRIMARY KEY REFERENCES movimiento (id),
    costo_base    NUMERIC(18,2) NOT NULL,
    ingreso       NUMERIC(18,2) NOT NULL,
    resultado     NUMERIC(18,2) NOT NULL
);

-- ---------- Eventos confiables
CREATE TABLE outbox (
    id            UUID         PRIMARY KEY,
    agregado_tipo VARCHAR(60)  NOT NULL,
    agregado_id   UUID         NOT NULL,
    tipo_evento   VARCHAR(80)  NOT NULL,
    payload       JSONB        NOT NULL,
    creado_en     TIMESTAMPTZ  NOT NULL,
    publicado_en  TIMESTAMPTZ
);
CREATE INDEX ix_outbox_pendientes ON outbox (creado_en) WHERE publicado_en IS NULL;

CREATE TABLE inbox (
    event_id     UUID         PRIMARY KEY,
    tipo_evento  VARCHAR(80)  NOT NULL,
    recibido_en  TIMESTAMPTZ  NOT NULL,
    procesado_en TIMESTAMPTZ
);
