package pe.nexus.agents;
import java.util.*;
import static pe.nexus.agents.Agents.*;
import static pe.nexus.agents.Agents.Mode.*;
public final class Checks {
 static int n;
 static void ok(boolean pass,String reason){if(!pass)throw new AssertionError(reason); n++;}
 interface Job{void run()throws Exception;}
 static void reject(Class<? extends Exception> type,Job j)throws Exception{
  try{j.run();}catch(Exception e){if(!type.isInstance(e))throw e;n++;return;}
  throw new AssertionError("Debió fallar: "+type);
 }
 static final String TASK="Revisa el IPERC de instalaciones eléctricas. DATO_PRIVADO";
 static class Fake implements Host{
  List<Request> sent=new ArrayList<>();
  List<String> contexts=new ArrayList<>();
  boolean stop,deny,denyTransfer,badQuote,noFunds,timeout,stopAfterFirst,empty;
  int reserved,transferred;
  String data="DATO_PRIVADO";
  public boolean cancelled(){return stop;}
  public boolean approvePlan(List<String> agents,Mode m,long cap){return !deny;}
  public boolean approveTransfer(String from,String to,String text){
   if(text.contains("DATO_PRIVADO"))throw new AssertionError("Sin filtrar");
   transferred++;return !denyTransfer;
  }
  public String approvedContext(String scope){contexts.add(scope);return data;}
  public String sanitize(String s){return s.replace("DATO_PRIVADO","[oculto]");}
  public long upperCostMicros(Request r){return badQuote?-1:10;}
  public String reserve(Request r,long max){return noFunds?null:"ticket"+(++reserved);}
  public String completeAndSettle(String t,Request r)throws Exception{
   if(!t.equals("ticket"+(sent.size()+1)))throw new AssertionError("Reserva inválida");
   sent.add(r);
   if(timeout)throw new java.util.concurrent.TimeoutException();
   if(stopAfterFirst)stop=true;
   return empty?" ":"Borrador "+r.agent+" DATO_PRIVADO";
  }
 }
 static String ask(Fake f,long cap)throws Exception{return Agents.run(f,"a","p",TASK,null,AUDITORIA,cap);}
 public static void main(String[] args)throws Exception{
  ok(all().size()==42,"tamaño");
  for(Profile p:all()){
   ok(rank(p.example).get(0).equals(p.id),"Selección "+p.id);
   ok(prompt(p.id).contains(p.method)&&prompt(p.id).contains(p.check)&&prompt(p.id).contains(p.challenge)&&!p.tools.isEmpty()&&!p.inputs.isEmpty(),"Contrato "+p.id);
  }
  ok(rank("¿Puedes ayudarme?").equals(Arrays.asList("director")),"sin datos");
  ok(rank("superandroid").get(0).equals("director"),"palabra parcial");
  ok(rank("Revisa el ANÁLISIS SÍSMICO").get(0).equals("estructuras"),"tildes");
  ok(rank("Abre Termux").get(0).equals("operador"),"operación");
  ok(rank("¿Cómo ahorrar tokens?").get(0).equals("ahorro"),"coste");
  ok(rank("Avisa de repos nuevos").get(0).equals("radar"),"novedades");
  ok(plan(TASK,null,EQUIPO).equals(Arrays.asList("sst","electrica")),"pareja");
  ok(plan(TASK,null,AUDITORIA).equals(Arrays.asList("sst","electrica","qa")),"auditoría");
  ok(plan(TASK,"excel",ECO).equals(Arrays.asList("excel")),"manual");
  ok(plan("verifica",null,AUDITORIA).equals(Arrays.asList("qa")),"no duplicar");
  ok(Agents.run(null,"a","p",TASK,null,LOCAL,0).contains("sst"),"local");
  ok(Agents.run(null,"a","p",TASK,"qa",LOCAL,0).contains("qa"),"local manual");
  reject(IllegalArgumentException.class,()->rank(""));
  reject(IllegalArgumentException.class,()->rank(new String(new char[12001]).replace((char)0,'w')));
  reject(IllegalArgumentException.class,()->plan(TASK,"inexistente",ECO));
  reject(IllegalArgumentException.class,()->scope("a","b:c","sst"));
  ok(!scope("a","p","sst").equals(scope("a","q","sst")),"proyectos");
  ok(!scope("a","p","sst").equals(scope("b","p","sst")),"cuentas");
  ok(!scope("a","p","sst").equals(scope("a","p","qa")),"perfiles");
  ok(!allowed("sst","gesto",Collections.singleton("gesto")),"fuera del rol");
  ok(!allowed("operador","gesto",Collections.emptySet()),"sin permiso");
  ok(allowed("operador","gesto",Collections.singleton("gesto")),"intersección");
  Fake happy=new Fake(); String finalText=ask(happy,30);
  ok(happy.sent.size()==3&&happy.reserved==3&&happy.transferred==2,"flujo");
  ok(happy.contexts.equals(Arrays.asList("agents:v1:a:p:sst","agents:v1:a:p:electrica","agents:v1:a:p:qa")),"ámbitos");
  ok(happy.sent.get(0).previous.isEmpty()&&happy.sent.get(2).previous.equals("Borrador electrica [oculto]"),"solo anterior");
  ok(finalText.contains("revisión profesional")&&happy.sent.get(2).system.contains("revisión profesional"),"aviso");
  for(Request r:happy.sent)ok(!(r.question+r.context+r.previous+finalText).contains("DATO_PRIVADO")&&r.maxOutput==900,"filtro "+r.agent);
  Fake eco=new Fake();Agents.run(eco,"a","p",TASK,null,ECO,10);
  ok(eco.sent.size()==1&&eco.sent.get(0).maxOutput==512,"eco");
  Fake cancelled=new Fake();cancelled.stop=true;
  reject(InterruptedException.class,()->ask(cancelled,50));
  ok(cancelled.sent.isEmpty(),"cancelación previa");
  Fake late=new Fake();late.stopAfterFirst=true;
  reject(InterruptedException.class,()->ask(late,50));
  ok(late.sent.size()==1,"cancelación intermedia");
  Fake denied=new Fake();denied.deny=true;
  reject(SecurityException.class,()->ask(denied,50));
  ok(denied.contexts.isEmpty()&&denied.sent.isEmpty(),"rechazar plan");
  Fake privateTeam=new Fake();privateTeam.denyTransfer=true;
  reject(SecurityException.class,()->ask(privateTeam,50));
  ok(privateTeam.sent.size()==1&&privateTeam.contexts.size()==1,"rechazar entrega");
  Fake no=new Fake();no.noFunds=true;
  reject(IllegalStateException.class,()->ask(no,30));ok(no.sent.isEmpty(),"sin reserva");
  Fake bad=new Fake();bad.badQuote=true;
  reject(IllegalStateException.class,()->ask(bad,30));ok(bad.reserved==0,"tarifa ausente");
  Fake small=new Fake();reject(IllegalArgumentException.class,()->ask(small,0));
  reject(IllegalStateException.class,()->ask(small,9));ok(small.reserved==0,"fondos insuficientes");
  Fake part=new Fake();reject(IllegalStateException.class,()->ask(part,29));ok(part.sent.size()==2,"tope compartido");
  Fake slow=new Fake();slow.timeout=true;
  reject(java.util.concurrent.TimeoutException.class,()->ask(slow,50));ok(slow.sent.size()==1,"sin reintento");
  Fake blank=new Fake();blank.empty=true;
  reject(IllegalStateException.class,()->ask(blank,50));ok(blank.sent.size()==1,"respuesta vacía");
  Fake big=new Fake();big.data=new String(new char[4001]);
  reject(IllegalStateException.class,()->ask(big,50));ok(big.reserved==0,"contexto excesivo");
  System.out.println("OK | "+n+" comprobaciones | 42 ejemplos de catálogo | proveedor simulado");
 }
}
