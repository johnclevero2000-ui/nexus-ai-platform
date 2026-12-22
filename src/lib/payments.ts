export const PAYMENT_STATUS: Record<string, string> = { pending: "Pendiente", approved: "Aprobada", rejected: "Rechazada" };

export const PAYMENT_ERRORS: Record<string, string> = {
  DEMO_MODE: "Las recargas están deshabilitadas en modo demostración.",
  UNAVAILABLE: "El servicio de IA no está disponible: las recargas están en pausa. Los créditos existentes se conservan.",
  BAD_OPERATION: "Número de operación no válido.",
  NO_MODELS: "Este paquete no se vende ahora porque no hay modelos disponibles de su nivel. No realices el pago.",
  ECONOMICS_REQUIRED: "Configura multiplicador y tipo de cambio en Administración.",
  PACKAGE_UNAVAILABLE: "Paquete no disponible.",
  AMOUNT_MISMATCH: "El importe no coincide con el del paquete.",
  DUPLICATE_PAYMENT: "Ese número de operación ya está registrado. Si es un error, contacta con soporte.",
  TOO_MANY_REQUESTS: "Tienes demasiadas solicitudes. Espera a que se revisen.",
  BLOCKED: "Tu cuenta está bloqueada.",
  NOT_PENDING: "La solicitud ya estaba resuelta.",
  REASON_REQUIRED: "Indica el motivo.",
};
