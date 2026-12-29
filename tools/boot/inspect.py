from pathlib import Path
import os,platform,shutil,subprocess,re
def read(p):
    try:return Path(p).read_text(errors='replace').strip().strip('\0')
    except OSError:return ''
def run(*cmd):
    try:
        return subprocess.run(cmd,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,
                              text=True,timeout=4).stdout.strip()
    except (OSError,subprocess.TimeoutExpired):return ''
def prop(unit,key,user=False):
    return run('systemctl',*(['--user'] if user else []),'show',unit,'-p',key,'--value')
def options(s):
    allow=('console','quiet','splash','logo.nologo','fullscreen_logo','fullscreen_logo_name',
           'vt.global_cursor_default','systemd.show_status','loglevel','plymouth.enable',
           'plymouth.ignore-serial-consoles','fbcon','video','systemd.unit','consoleblank')
    return [k for k in s.split() if k.split('=')[0] in allow]
def dashboard_info(root,unit):
    main=read(root/'ui/qml/main.qml')
    picker=read(root/'ui/qml/infotainment/NovaPicker.qml')
    face=read(root/'ui/qml/infotainment/NovaFace.qml')
    brand='Starlo' if 'text: "Starlo"' in main else 'VISTEON' if 'text: "VISTEON"' in main else 'unknown'
    look='three bots' if 'Cyan face' in picker and 'id: eyes' in face else 'Direct emblems' if 'id: mark' in face else 'older or unknown'
    print('Dashboard branding',brand,'assistant',look)
    command=prop(unit,'ExecStart',True)
    print('Service matches running dashboard',str(root/'build/cluster_ui') in command)
    releases=[p.parent for p in root.parent.glob('starlo.*/faces.py')]
    print('Faces releases',len(releases))
    if releases:
        last=max(releases,key=lambda p:p.stat().st_mtime)
        dropins=Path.home()/'.config/systemd/user'/f'{unit}.d'
        print('Latest Faces',last.name,'running',last==root,
              'built',(last/'build/cluster_ui').is_file(),'first frame',(last/'first-frame').exists(),
              'recovery pending',(last/'ui-pending').exists(),
              'persistent',any(str(last/'build/cluster_ui') in read(p) for p in dropins.glob('*-faces.conf')))
def show():
    print('Model',read('/proc/device-tree/model'),platform.release(),platform.machine())
    print('OS',next((s for s in read('/etc/os-release').splitlines() if s.startswith('PRETTY_NAME=')),'unknown'))
    boot=Path('/boot/firmware') if Path('/boot/firmware/config.txt').exists() else Path('/boot')
    print('Boot',boot,run('findmnt','-no','FSTYPE','--target',str(boot)),shutil.disk_usage(boot).free//1048576,'MiB free')
    cfg=read(boot/'config.txt')
    for line in cfg.splitlines():
        if re.match(r'^(?:\[|disable_splash|auto_initramfs|initramfs|kernel=|cmdline=|include |dtoverlay=vc4|display_auto_detect|disable_fw_kms_setup|os_prefix=)',line):
            print('Config',line[:100])
    cmd=read(boot/'cmdline.txt')
    print('Cmdline lines',len(cmd.splitlines()),options(cmd))
    print('Running flags',options(read('/proc/cmdline')))
    print('Active console',read('/sys/class/tty/console/active'),'VT',read('/sys/class/tty/tty0/active'))
    print('Framebuffer',read('/sys/class/graphics/fb0/virtual_size'),read('/sys/class/graphics/fb0/name'))
    for x in Path('/sys/class/drm').glob('card*-*/status'):
        if read(x)=='connected':print('Display',x.parent.name,read(x.parent/'modes').splitlines()[:2])
    for f in list(boot.glob('initramfs*'))+[Path('/boot/initrd.img-'+platform.release())]:
        if f.is_file():print('Boot image',f.name,f.stat().st_size)
    print('Kernel splash symbols',sorted(set(re.findall(r'\b\w*fullscreen_logo\w*',read('/proc/kallsyms'))))[:8])
    print('Tools',{k:bool(shutil.which(k) or Path('/usr/sbin',k).exists()) for k in
                   ['update-initramfs','lsinitramfs','configure-splash','plymouth','raspi-config']})
    print('Boot target',run('systemctl','get-default'),'linger',run('loginctl','show-user',str(os.getuid()),'-p','Linger','--value'))
    for unit in ('getty@tty1.service','display-manager.service','plymouth-start.service','ssh.service'):
        print(unit,prop(unit,'ActiveState'),prop(unit,'UnitFileState'))
    args=prop('getty@tty1.service','ExecStart')
    print('TTY1 agetty', 'agetty' in args,'auto-login','--autologin' in args or ' -a ' in args,
          'no-clear','--noclear' in args,'no-issue','--noissue' in args)
    print('Sessions',[(prop('session-'+k.split()[0]+'.scope','ActiveState'),
          run('loginctl','show-session',k.split()[0],'-p','Type','-p','TTY','-p','Remote','--value').splitlines())
          for k in run('loginctl','list-sessions','--no-legend').splitlines()[:5] if k.split()])
    print('Foreground VT',read('/sys/class/tty/tty0/active'),'consoles',read('/sys/class/tty/console/active'))
    print('Display manager',prop('display-manager.service','Id'))
    events=run('journalctl','-b','--no-pager','-o','short-monotonic',
               '-u','getty@tty*.service','-u','lightdm.service','-u','gdm.service',
               '-u','sddm.service','-u','greetd.service','-n','150')
    for line in events.splitlines():
        stamp=re.match(r'^\[\s*([0-9.]+)\]',line)
        service=re.search(r'\b(getty@tty\d+|lightdm|gdm|sddm|greetd)\.service\b',line)
        action=re.search(r'\b(Starting|Started|Stopped|Stopping|Failed)\b',line)
        if stamp and service and action:
            print('Boot event',stamp[1],service[1],action[1])
    for n in range(1,8):
        unit='getty@tty%d.service'%n
        state=prop(unit,'ActiveState')
        if n==1 or state in ('active','activating','failed'):
            args=prop(unit,'ExecStart')
            print(unit,state,'wait-cr','--wait-cr' in args,'auto-login','--autologin' in args or ' -a ' in args,
                  'Starlo override','90-starlo-wait.conf' in prop(unit,'DropInPaths'))
    print('Hushlogin',Path.home().joinpath('.hushlogin').exists())
    print('Profile starts graphics',any(re.search(r'\b(startx|labwc|wayfire|cage|cluster_ui)\b',read(Path.home()/n)) for n in ['.profile','.bash_profile','.bashrc']))
    for unit in ['visteon-backend.service','visteon-cluster-ui.service']:
        pid=prop(unit,'MainPID',True)
        print(unit,prop(unit,'ActiveState',True),'start seconds',int(prop(unit,'ExecMainStartTimestampMonotonic',True) or 0)/1e6)
        if unit.startswith('visteon-cluster') and pid and pid!='0':
            try:root=Path('/proc',pid,'exe').resolve(strict=True).parents[1]
            except OSError:continue
            dashboard_info(root,unit)
            print('First frame matches current process',read(root/'first-frame').split()[:1]==[pid],
                  'V22 loader','id: v22Startup' in read(root/'ui/qml/main.qml'))
            env=read('/proc/'+pid+'/environ').split('\0')
            print('Dashboard',root.name,'splash loader','IntroSplash' in read(root/'ui/qml/main.qml'),
                  'skip intro','VISTEON_SKIP_INTRO=1' in env,'first frame',read(root/'first-frame').split()[-1:])
            print('Qt platform',next((a for a in env if a.startswith('QT_QPA_PLATFORM=')),'default'))
    unit='visteon-cluster-ui.service'
    print('UI result',prop(unit,'Result',True),'restarts',prop(unit,'NRestarts',True),'enabled',prop(unit,'UnitFileState',True))
    logs=run('journalctl','--user','-b','-u',unit,'--no-pager','-o','cat','-n','150').lower()
    print('UI log indicators',[x for x in ('permission denied','failed to open','cannot open display','could not connect to display','egl error','failed to create','failed to load component','segmentation fault','start request repeated') if x in logs])
    print(run('systemd-analyze','time'))
    print('STARTUP_REPORT_COMPLETE')
if __name__=='__main__':show()
