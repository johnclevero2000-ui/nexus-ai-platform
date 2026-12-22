"use client";

import Script from "next/script";
import { useEffect, useRef } from "react";

declare global {
  interface Window {
    turnstile?: { render(el: HTMLElement, options: object): string; reset(id: string): void; remove(id: string): void };
  }
}

const SITE_KEY = process.env.NEXT_PUBLIC_TURNSTILE_SITE_KEY;

/** Turnstile. El token se renueva tras cada intento (resetKey). */
export function Captcha({ resetKey }: { resetKey: unknown }) {
  const box = useRef<HTMLDivElement>(null);
  const widget = useRef<string>(undefined);
  useEffect(() => {
    if (widget.current) window.turnstile?.reset(widget.current);
  }, [resetKey]);
  useEffect(() => () => {
    if (widget.current) window.turnstile?.remove(widget.current);
    widget.current = undefined;
  }, []);
  if (!SITE_KEY) return null;
  return (
    <>
      <Script src="https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit" onReady={() => {
        if (box.current && !widget.current)
          widget.current = window.turnstile?.render(box.current, { sitekey: SITE_KEY, theme: "dark", "response-field-name": "captchaToken" });
      }} />
      <div ref={box} />
    </>
  );
}
