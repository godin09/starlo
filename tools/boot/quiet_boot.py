from pathlib import Path
import os, sys, subprocess, tempfile, shutil, re, fcntl

def require(ok, message):
    if not ok:
        raise SystemExit(message)

def plan(config, cmd):
    require(not re.search(r'(?im)^\s*(?:cmdline|os_prefix|boot_ramdisk)\s*=',config), 'Custom boot paths. No changes.')
    require(len(cmd.splitlines())==1 and not any(c in cmd for c in "'\"\0#"), 'Unexpected cmdline format.')
    words=cmd.split()
    require(sum(x.startswith('root=') for x in words)==1, 'Unexpected root device.')
    flags=['quiet','logo.nologo','vt.global_cursor_default=0','systemd.show_status=false','plymouth.enable=0','loglevel=3']
    remove={x.partition('=')[0] for x in flags}|{'splash','fullscreen_logo','fullscreen_logo_name'}
    keep=[x for x in words if x.partition('=')[0] not in remove]
    keep=['console=tty3' if x in ('console=tty1','console=tty0') else x for x in keep]
    new=' '.join(keep+flags)
    require(len(new.encode())<1024,'Kernel command line too long.')
    marker='\n[all]\n# Starlo V22 quiet startup\ndisable_splash=1\n'
    return config if config.endswith(marker) else config+marker, new+'\n'

def write(path, data):
    with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as f:
        tmp=Path(f.name)
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    try:
        os.chmod(tmp,0o644)
        os.replace(tmp,path)
        require(path.read_bytes()==data,'Write verification failed')
    finally:
        tmp.unlink(missing_ok=True)

def update(files, backup, undo):
    if undo:
        require((backup/'ready').is_file(),'No completed backup.')
        for path in files:
            require(path.read_bytes() in [(backup/(path.name+s)).read_bytes() for s in ('.before','.after')], 'Boot files changed independently. Restore stopped.')
        for path in files:
            write(path,(backup/(path.name+'.before')).read_bytes())
        os.sync()
        print('ORIGINAL_BOOT_FILES_RESTORED')
        return
    before=[p.read_bytes() for p in files]
    after=[s.encode() for s in plan(*(b.decode() for b in before))]
    if before==after:
        print('QUIET_FLAGS_ALREADY_SET')
        return
    require(not backup.exists(),'Backup already exists. Check previous changes first.')
    backup.mkdir(mode=0o700)
    for p,a,b in zip(files,before,after):
        (backup/(p.name+'.before')).write_bytes(a)
        (backup/(p.name+'.after')).write_bytes(b)
    (backup/'ready').touch()
    os.sync()
    try:
        for path,data in zip(files,after):
            write(path,data)
        os.sync()
    except BaseException:
        update(files,backup,True)
        raise
    print('QUIET_BOOT_FILES_VERIFIED',backup)

def login_plan():
    def prop(key):
        return subprocess.check_output(['systemctl','show','getty@tty1.service','-p',key,'--value'],text=True).strip()
    if prop('ActiveState')!='active':
        print('TTY1 inactive. Login configuration unchanged.')
        return None
    if prop('DropInPaths') or '--autologin' in prop('ExecStart'):
        print('Custom tty1 or autologin preserved. Login text may remain.')
        return None
    unit=Path(prop('FragmentPath'))
    if unit.name!='getty@.service' or not unit.is_file():
        return None
    lines=[s for s in unit.read_text().splitlines() if s.startswith('ExecStart=')]
    if len(lines)!=1 or not re.match(r'ExecStart=-?/(usr/)?sbin/agetty ',lines[0]) or lines[0].endswith(chr(92)) or '--autologin' in lines[0] or ' -a ' in lines[0]:
        return None
    return ('[Service]\nExecStart=\n'+lines[0].replace('/agetty ','/agetty --wait-cr ',1)+'\n').encode()

def verify_existing(files,backup,drop):
    saved=backup/'tty1.conf'
    def regular(p):
        return p.is_file() and not p.is_symlink()
    require(regular(backup/'ready') and regular(saved) and regular(drop)
            and saved.read_bytes()==drop.read_bytes() and b'--wait-cr ' in saved.read_bytes(),
            'TTY1 settings do not match a saved Starlo installation. No changes.')
    require(all(regular(backup/(p.name+suffix)) for p in files for suffix in ('.before','.after')),
            'Incomplete boot backup. No changes.')
    expected=plan(*[(backup/(p.name+'.before')).read_bytes().decode() for p in files])
    require(all(p.read_bytes()==(backup/(p.name+'.after')).read_bytes()==value.encode()
                for p,value in zip(files,expected)), 'Boot files differ from saved settings. No changes.')
    print('QUIET_BOOT_ALREADY_CONFIGURED')

LOGIN_RULE=b'[Unit]\nConditionPathExists=/boot/firmware/starlo-enable-tty1\n'

def login_rule(path,enable):
    require(not path.is_symlink() and (not path.exists() or
            (path.is_file() and path.read_bytes()==LOGIN_RULE)), 'Unexpected tty1 rule. No changes.')
    if enable and not path.exists():
        write(path,LOGIN_RULE)
    if not enable and path.exists():
        path.unlink()
    os.sync()

def main(mode):
    require(mode in ('apply','rollback','status','hide','restore-login') and os.geteuid()==0,'Use the PowerShell launcher.')
    require('Raspberry Pi 4 Model B' in Path('/proc/device-tree/model').read_text(),'Expected Pi 4 Model B.')
    boot=Path('/boot/firmware')
    require(os.path.ismount(boot) and shutil.disk_usage(boot).free>1048576,'Check firmware mount and free space.')
    files=[boot/'config.txt',boot/'cmdline.txt']
    require(all(p.is_file() and not p.is_symlink() for p in files),'Missing or linked boot files.')
    backup=Path('/var/backups/starlo-quiet-v22')
    drop=Path('/etc/systemd/system/getty@tty1.service.d/90-starlo-wait.conf')
    rule=drop.with_name('95-starlo-display.conf')
    if mode=='status':
        verify_existing(files,backup,drop)
        flags=Path('/proc/cmdline').read_text().split()
        loaded=subprocess.check_output(['systemctl','show','getty@tty1.service','-p','DropInPaths','--value'],text=True)
        active=all(f in flags for f in ('logo.nologo','quiet','vt.global_cursor_default=0','systemd.show_status=false','plymouth.enable=0','loglevel=3'))
        print('QUIET_FLAGS_AND_TTY1_LOADED' if active and str(drop) in loaded else 'REBOOT_TO_LOAD_SETTINGS')
        if rule.exists():
            print('TTY1 rule loaded',str(rule) in loaded,'service',subprocess.check_output(
                ['systemctl','show','getty@tty1.service','-p','ActiveState','--value'],text=True).strip())
        return
    with open('/run/starlo-boot.lock','w') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        saved=backup/'tty1.conf'
        if mode=='hide':
            verify_existing(files,backup,drop)
            require(not (boot/'starlo-enable-tty1').exists(),'TTY1 recovery file present. No changes.')
            args=subprocess.check_output(['systemctl','show','getty@tty1.service','-p','ExecStart','--value'],text=True)
            require('--wait-cr' in args and '--autologin' not in args and ' -a ' not in args,'Unexpected tty1 command.')
            login_rule(rule,True)
            print('STARLO_TTY1_HIDDEN_NEXT_BOOT')
            return
        if mode=='restore-login':
            login_rule(rule,False)
            print('TTY1_RESTORED_NEXT_BOOT')
            return
        if mode=='rollback':
            login_rule(rule,False)
            if saved.exists() and drop.exists():
                require(drop.read_bytes()==saved.read_bytes(),'TTY1 configuration changed independently.')
                drop.unlink()
            update(files,backup,True)
            return
        if drop.exists() or drop.is_symlink():
            verify_existing(files,backup,drop)
            return
        settings=login_plan()
        if settings:
            require(not drop.exists() and not drop.is_symlink(),'TTY1 override already present.')
        update(files,backup,False)
        if settings and (backup/'ready').exists():
            saved.write_bytes(settings)
            drop.parent.mkdir(exist_ok=True)
            write(drop,settings)
            os.sync()
            print('TTY1_PRESS_ENTER_FOR_LOGIN')
        print('REBOOT_REQUIRED')

if __name__=='__main__':
    main(sys.argv[1])
