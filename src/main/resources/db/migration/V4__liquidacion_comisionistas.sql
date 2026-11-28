-- Liquidación de comisionistas (HU-66 · RF-54 · CU-31, 27-nov). El administrador cierra un
-- periodo y registra el pago a un comisionista de todas sus comisiones pendientes hasta una
-- fecha. V1 ya traía la tabla y comision.liquidacion_id, sin uso hasta hoy (la tabla está
-- vacía, por eso los DEFAULT temporales solo sirven para poder declarar NOT NULL).

ALTER TABLE liquidacion_comisionista
    ADD COLUMN fecha_pago     DATE         NOT NULL DEFAULT CURRENT_DATE,
    ADD COLUMN referencia     VARCHAR(100) NOT NULL DEFAULT '',
    ADD COLUMN comisiones     INTEGER      NOT NULL DEFAULT 0,
    ADD COLUMN registrada_por UUID         NOT NULL DEFAULT '00000000-0000-0000-0000-000000000000',
    ADD COLUMN notas          VARCHAR(500);

ALTER TABLE liquidacion_comisionista
    ALTER COLUMN fecha_pago DROP DEFAULT,
    ALTER COLUMN referencia DROP DEFAULT,
    ALTER COLUMN comisiones DROP DEFAULT,
    ALTER COLUMN registrada_por DROP DEFAULT,
    ADD CONSTRAINT ck_liquidacion_total CHECK (total > 0),
    ADD CONSTRAINT ck_liquidacion_comisiones CHECK (comisiones > 0),
    ADD CONSTRAINT ck_liquidacion_periodo CHECK (periodo_desde <= periodo_hasta),
    ADD CONSTRAINT ck_liquidacion_referencia CHECK (length(btrim(referencia)) >= 3),
    -- La misma referencia de pago no se registra dos veces para el mismo comisionista.
    ADD CONSTRAINT uq_liquidacion_referencia UNIQUE (comisionista_id, referencia);

CREATE INDEX ix_liquidacion_comisionista ON liquidacion_comisionista (comisionista_id, liquidada_en DESC);

-- Comisiones de comisionista que aún no se pagan.
CREATE INDEX ix_comision_por_liquidar ON comision (comisionista_id)
    WHERE liquidacion_id IS NULL AND comisionista_id IS NOT NULL;

-- Una liquidación es definitiva: el desglose de la comisión no cambia nunca y liquidacion_id
-- solo pasa de NULL a un valor. Las liquidaciones tampoco se editan ni se borran.
CREATE OR REPLACE FUNCTION proteger_comision()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Las comisiones no se borran';
    END IF;
    IF (NEW.movimiento_id, NEW.base, NEW.porcentaje, NEW.total, NEW.parte_acciones_ud,
        NEW.parte_comisionista, NEW.comisionista_id)
        IS DISTINCT FROM
       (OLD.movimiento_id, OLD.base, OLD.porcentaje, OLD.total, OLD.parte_acciones_ud,
        OLD.parte_comisionista, OLD.comisionista_id) THEN
        RAISE EXCEPTION 'El desglose de una comisión no cambia';
    END IF;
    IF OLD.liquidacion_id IS NOT NULL AND NEW.liquidacion_id IS DISTINCT FROM OLD.liquidacion_id THEN
        RAISE EXCEPTION 'La comisión ya está liquidada';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_comision_protegida
BEFORE UPDATE OR DELETE ON comision
FOR EACH ROW
EXECUTE FUNCTION proteger_comision();

CREATE TRIGGER trg_liquidacion_append_only
BEFORE UPDATE OR DELETE ON liquidacion_comisionista
FOR EACH ROW
EXECUTE FUNCTION rechazar_cambios_libro();
