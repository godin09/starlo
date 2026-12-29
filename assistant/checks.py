import subprocess,json
cases=[("Who is the chief minister of Tamil Nadu?","verify the current chief minister"),
("What is your name?","I'm Nova"),
("Who is the CEO of Google?","Sundar Pichai"),
("What's your name?","I'm Nova"),
("Who is Google's CEO?","Sundar Pichai"),
("Who is the C E O of Google?","Sundar Pichai"),
("Who is the CEO of Example Inc?","can't verify"),
("What's the latest news?","live information"),
("Will it rain today?","live information"),
("Clear our conversation","cleared"),("Ask online how does a rainbow form?","Online unavailable"),("Test online link","phone link"),
("Who is the first president of India?","Rajendra Prasad"),
("Who is the first prime minister of India?","Jawaharlal Nehru"),
("Who is the chief minister of Tamil Nadu?","verify the current chief minister"),
("Who is the current governor of Texas?","verified"),
("Clear our conversation","cleared"),
("Hi Nova","day"),
("Just listen","listening"),
("Help me think it through","fixture"),
("Forget this conversation","cleared"),
("I had a rough day","What happened?"),
("I missed a deadline and feel embarrassed","[Local AI] fixture"),
("I missed the bus","[Local AI] fixture"),
("Missed calls","No recent calls available."),
("Call history","No recent calls available."),
("Clear our conversation","cleared"),
("I feel overwhelmed","hard"),
("I passed my exam","moment"),
("Do not call Karthik","No action"),
("Clear our conversation","cleared"),
("Help me think it through","decision")]
cases += [
("Explain how a car engine works.","pistons"),("Explain that in simpler words.","crankshaft"),
("Why does ice float on water?","less dense"),("Tell me more","less dense"),
("I'm really worried about my exams","preparation"),("The result","low mark"),
("What should I do?","practice question"),("What did I just say?","What should I do"),
("Clear our conversation","cleared"),("What were we talking about?","don't have"),
("I had a really bad day","What happened"),("I'm worried","worrying"),
("Just listen","listening"),("I am worried about my exams","going through"),
("Clear our conversation","cleared")]
cases += [
("My project isn't working","frustrating"),("Just listen","listening"),
("I am overwhelmed","carry"),("What should I do","five minutes"),
("Change the topic","mind"),("I had a fight with my friend","between you"),
("Give me advice","noticed"),("That's not what I meant","misunderstood"),
("Clear our conversation","cleared"),("I am worried about my exams","preparation"),
("I haven't studied enough","revision plan"),("Yes","ten minutes"),
("What did I say earlier","worried about my exams"),("I passed my exam","great news"),
("Clear our conversation","cleared"),("What did I say earlier","don't have"),
("I failed my exam","sting"),("Just listen","listening"),
("I don't know","explain it all"),("Clear our conversation","cleared")]
p=subprocess.run(['./worker','replay'],input=''.join(json.dumps(dict(question=q,data={}))+'\n' for q,_ in cases),text=True,stdout=subprocess.PIPE,timeout=45,check=True)
lines=p.stdout.splitlines()
if len(lines)!=len(cases):raise SystemExit('Incomplete conversation replay')
for (q,w),line in zip(cases,lines):
    row=json.loads(line)
    if w not in row['text'] or row['action']:raise SystemExit('Dialogue replay failed: '+q+' '+str(row))
print('DIALOGUE_REPLAY_PASS',len(cases))

