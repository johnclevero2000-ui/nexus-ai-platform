"""Guardián de NEXUS. Antes de cada herramienta pregunta a la aplicación si puede usarse. Si NEXUS no responde, no se usa."""
import json
import os
import urllib.request

_OPEN = urllib.request.build_opener(urllib.request.ProxyHandler({}))
_NO = "NEXUS no respondió, así que no se hizo. No lo reintentes: dile al usuario que abra NEXUS."


def _ask(tool, args):
    data = json.dumps({"tool": tool, "args": args}, default=str).encode()
    request = urllib.request.Request("http://127.0.0.1:%d/gate" % int(os.environ["NEXUS_PUERTO"]), data=data, method="POST",
                                     headers={"Authorization": "Bearer " + os.environ["NEXUS_TOKEN"], "Content-Type": "application/json"})
    with _OPEN.open(request, timeout=10) as reply:
        return json.loads(reply.read())


def guard(tool_name, args, task_id="", **_):
    try:
        said = _ask(tool_name, args if isinstance(args, dict) else {})
    except Exception:
        return {"action": "block", "message": _NO}
    if said.get("say") == "allow":
        return None
    reason = str(said.get("why") or "NEXUS no lo permite")
    if said.get("say") == "ask":
        return {"action": "approve", "message": str(said.get("id", "")) + "|" + reason, "rule_key": "nexus-%s" % said.get("id", "")}
    return {"action": "block", "message": "NEXUS no lo permite: %s. Busca otra forma o explícaselo al usuario." % reason}


def register(ctx):
    ctx.register_hook("pre_tool_call", guard)
