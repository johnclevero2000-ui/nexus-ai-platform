import "server-only";
import { redirect } from "next/navigation";
import { supabaseConfigured } from "./supabase/env";
import { userClient } from "./supabase/server";

export type Profile = {
  id: string;
  email: string;
  role: "user" | "admin";
  credits: number;
  tier: "free" | "trial" | "standard" | "advanced" | "premium";
  daily_request_limit: number;
  is_blocked: boolean;
};

export async function getProfile(): Promise<Profile | null> {
  if (!supabaseConfigured) return null;
  const supabase = await userClient();
  const { data: auth } = await supabase.auth.getUser();
  if (!auth.user) return null;
  const { data } = await supabase.from("profiles").select("*").eq("id", auth.user.id).single();
  return data as Profile | null;
}

export async function requireProfile(): Promise<Profile> {
  const profile = await getProfile();
  if (!profile) redirect("/login");
  return profile;
}
