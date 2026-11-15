-- Fondo de Acciones UD (15-nov): la cuenta de la plataforma a la que entra su parte de cada
-- comisión cobrada (la comisión total si la orden no tiene comisionista, o el porcentaje de
-- Acciones UD si lo tiene; parámetros en /admin/comisiones/parametros). Lo consultan el
-- administrador y la junta directiva.
--
-- Trazabilidad: el libro es append-only (trigger), cada movimiento guarda el saldo que dejó,
-- una secuencia sin huecos por cuenta y de dónde vino (movimiento, orden, usuario,
-- comisionista, mercado, porcentajes). El saldo de fondo_cuenta siempre es el del último
-- movimiento; se bloquea con FOR UPDATE para que dos liquidaciones no se pisen.

CREATE TABLE fondo_cuenta (
    id             SMALLINT      PRIMARY KEY CHECK (id = 1),
    saldo          NUMERIC(18,2) NOT NULL DEFAULT 0,
    movimientos    BIGINT        NOT NULL DEFAULT 0,
    actualizado_en TIMESTAMPTZ   NOT NULL
);

CREATE TABLE fondo_movimiento (
    id                 UUID          PRIMARY KEY,
    secuencia          BIGINT        NOT NULL UNIQUE,
    tipo               VARCHAR(20)   NOT NULL CHECK (tipo IN ('COMISION')),
    -- Lo que entró al fondo (parte de Acciones UD) y el saldo que dejó.
    monto              NUMERIC(18,2) NOT NULL CHECK (monto >= 0),
    saldo              NUMERIC(18,2) NOT NULL,
    -- Desglose de la comisión de la que sale.
    base               NUMERIC(18,2) NOT NULL,
    porcentaje         NUMERIC(5,2)  NOT NULL,
    comision_total     NUMERIC(18,2) NOT NULL,
    parte_comisionista NUMERIC(18,2) NOT NULL,
    -- Origen.
    movimiento_id      UUID          NOT NULL UNIQUE REFERENCES movimiento (id),
    orden_id           UUID,
    usuario_id         UUID          NOT NULL,
    comisionista_id    UUID,
    tipo_movimiento    VARCHAR(30)   NOT NULL,
    ticker             VARCHAR(12),
    ocurrido_en        TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_fondo_partes CHECK (monto + parte_comisionista = comision_total)
);
CREATE INDEX ix_fondo_movimiento_fecha ON fondo_movimiento (ocurrido_en DESC);
CREATE INDEX ix_fondo_movimiento_comisionista ON fondo_movimiento (comisionista_id);

CREATE TRIGGER trg_fondo_movimiento_append_only
BEFORE UPDATE OR DELETE ON fondo_movimiento
FOR EACH ROW
EXECUTE FUNCTION rechazar_cambios_libro();

-- Comisiones cobradas antes de existir el fondo, en el orden en que ocurrieron.
INSERT INTO fondo_movimiento (id, secuencia, tipo, monto, saldo, base, porcentaje, comision_total,
    parte_comisionista, movimiento_id, orden_id, usuario_id, comisionista_id, tipo_movimiento, ticker, ocurrido_en)
SELECT gen_random_uuid(),
       ROW_NUMBER() OVER w,
       'COMISION',
       c.parte_acciones_ud,
       SUM(c.parte_acciones_ud) OVER w,
       c.base, c.porcentaje, c.total, c.parte_comisionista,
       m.id, m.orden_id, m.usuario_id, c.comisionista_id, m.tipo, m.ticker, m.ocurrido_en
FROM comision c
JOIN movimiento m ON m.id = c.movimiento_id
WINDOW w AS (ORDER BY m.ocurrido_en, m.id ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW);

INSERT INTO fondo_cuenta (id, saldo, movimientos, actualizado_en)
SELECT 1, COALESCE(SUM(monto), 0), COUNT(*), now() FROM fondo_movimiento;
