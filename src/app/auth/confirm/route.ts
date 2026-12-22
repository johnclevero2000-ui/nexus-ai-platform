import { NextResponse, type NextRequest } from "next/server";
import { userClient } from "@/lib/supabase/server";

export async function GET(request: NextRequest) {
  const code = request.nextUrl.searchParams.get("code");
  const ok = code ? !(await (await userClient()).auth.exchangeCodeForSession(code)).error : false;
  return NextResponse.redirect(new URL(ok ? "/" : "/login", request.url));
}
