import json,pathlib
root=pathlib.Path(__file__).resolve().parent
def quote(o):
 if isinstance(o,list):return "new String[]{"+",".join(map(quote,o))+"}"
 return json.dumps(o,ensure_ascii=False)
lines=[]
for file in sorted((root/'profiles').glob('*.json')):
 d=json.loads(file.read_text(encoding='utf8'))
 assert d['id']==file.stem
 lines.append('    add('+','.join(quote(d[k]) for k in ['id','name','area','triggers','inputs','method','check','output','example','tools','challenge','professionalReview'])+');')
(root.parent/'core/src/main/java/pe/nexus/agents/Catalog.java').write_text('''package pe.nexus.agents;
// Generated from profiles by rebuild.py
final class Catalog {
  private static void add(String id,String name,String area,String[] keys,String[] inputs,String method,String check,String out,String example,String[] tools,String challenge,boolean review){
    Agents.register(new Agents.Profile(id,name,area,keys,inputs,method,check,out,example,tools,challenge,review));
  }
  static void load(){
'''+ '\n'.join(lines)+'\n  }\n}\n',encoding='utf8')
