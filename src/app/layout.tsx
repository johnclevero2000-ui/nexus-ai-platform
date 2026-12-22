import type { Metadata, Viewport } from "next";
import "./globals.css";

export const metadata: Metadata = { title: "NEXUS AI", description: "Plataforma multimodelo de IA" };
export const viewport: Viewport = { themeColor: "#0a0b10", width: "device-width", initialScale: 1, interactiveWidget: "resizes-content" };

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="es">
      <body>{children}</body>
    </html>
  );
}
