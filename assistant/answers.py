import json,os,subprocess as sp,tempfile,sys

def test():
    def music(**changes):
        return dict(bluetooth=dict(media=dict(dict(available=True,title='Midnight Drive',artist='Demo Artist',album='After Dark'),**changes)))
    def route(**changes):
        return dict(clock='23:59:00',ble=dict(dict(connected=True,navigation_valid=True,navigation_ready=True,navigation_age_ms=200,
            navigation=dict(active=True,route_id='test',destination_name='Central Station',remaining_time_s=120,remaining_m=2100)),**changes))
    battery=dict(sensor_valid=True,sensor_source='ble',sensor_age_ms=500,battery=12.3,battery_percent=72)
    rows=[]
    def add(question,data,contains):
        rows.append(dict(question=question,data=data,age=0,kind='',expected='',contains=contains))
    add('What song is playing?',music(),'Midnight Drive')
    add("Who's it by?",music(),'Demo Artist')
    add('Which album is it from?',music(),'After Dark')
    add('Who sings it?',music(artist='New Artist'),'New Artist')
    add('Who is singing this song?',music(artist=''),'Artist is unavailable')
    add('Who is this track by?',music(available=False),'media is unavailable')
    add('Where are we headed?',route(),'Central Station')
    add('How far away is it?',route(),'2.1 kilometres')
    add('When will we reach?',route(),'00:01')
    add('Where am I going?',route(navigation_age_ms=6000),'fresh guidance')
    add('Who is it by?',music(),'Do you mean')
    add('Why is my battery warning on?',battery,'12.3 volts. Charge is 72 percent.')
    add('Again',dict(battery,battery=0),'zero volts')
    add('Why is my battery voltage low?',dict(battery,sensor_age_ms=3000),'current voltage reading')
    add('Why is my battery low?',dict(battery,sensor_valid=False),'current voltage reading')
    add('What is my phone battery?',battery,'phone’s battery')
    add('What is my battery percentage?',battery,'72 percent')
    add('Do not call Karthik',{},'No action')
    with tempfile.TemporaryDirectory() as tmp:
        env=dict(os.environ,XDG_RUNTIME_DIR=tmp,VISTEON_PLACES=tmp+'/missing')
        r=sp.run(['./worker','replay'],input=''.join(json.dumps(row)+'\n' for row in rows),text=True,
                 stdout=sp.PIPE,timeout=45,check=True,env=env)
        lines=r.stdout.splitlines()
        if len(lines)!=len(rows):sys.exit('Incomplete replay')
        for row,line in zip(rows,lines):
            response=json.loads(line)
            if row['contains'] not in response['text']:sys.exit('Unexpected answer for '+row['question'])
            if row['contains']=='current voltage reading' and ('12.3' in response['text'] or '72' in response['text']):sys.exit('Stale data')
            if response.get('action',{}).get('kind'):sys.exit('Unexpected proposal')
            if row['question'] in ("Who's it by?",'Where are we headed?','When will we reach?','Why is my battery warning on?'):
                print(row['question'],response['text'])
    print('ANSWERS_PASS',len(rows))

if __name__=="__main__":test()
