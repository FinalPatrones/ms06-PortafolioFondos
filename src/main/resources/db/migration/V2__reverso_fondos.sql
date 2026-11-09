-- Compensación de la saga de fondos: si Alpaca rechaza la transferencia de un depósito o
-- un retiro (TransferenciaRechazada de ms05), ms06 registra el movimiento inverso. El libro
-- sigue siendo append-only: no se borra ni se edita el original.
INSERT INTO tipo_movimiento (codigo, descripcion, signo) VALUES
    ('REVERSO_DEPOSITO', 'Reverso de un depósito rechazado por el custodio', -1),
    ('REVERSO_RETIRO', 'Reverso de un retiro rechazado por el custodio', 1);
