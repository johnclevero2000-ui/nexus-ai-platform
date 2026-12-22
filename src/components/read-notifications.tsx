"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

export function ReadNotifications() {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  async function read() {
    setBusy(true);
    await fetch("/api/notifications", { method: "POST" }).catch(() => null);
    setBusy(false);
    router.refresh();
  }
  return <button className="btn" disabled={busy} onClick={read}>Marcar como leídos</button>;
}
