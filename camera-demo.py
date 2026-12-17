#!/usr/bin/env python3
"""Local-only classroom sandbox. All data lives under a private temporary directory."""
import base64
import json
import os
from pathlib import Path
import secrets
import signal
import socket
import subprocess as sp
import tempfile
import time

ROOT = Path(__file__).resolve().parent
os.chdir(ROOT)
host = '127.0.0.1'
ports = dict(postgres=34671, api=34673, admin=34674, member=34675)
offset = int(os.getenv('MONO_PORT_OFFSET','0'))
ports = {name:port+offset for name,port in ports.items()}
children = []


def launch(command, work, log, **env):
    child = sp.Popen(command, cwd=work, env={**os.environ, **env}, stdout=log, stderr=sp.STDOUT)
    children.append(child)
    return child


def wait_for(child, port):
    for _ in range(180):
        if child.poll() is not None:
            raise RuntimeError(f'演示服务启动失败，端口 {port}')
        try:
            with socket.create_connection((host, port), .25):
                return
        except OSError:
            time.sleep(.25)
    raise TimeoutError(port)


def build():
    for work in ['admin-web', 'miniapp']:
        if not (ROOT/work/'node_modules/.bin/vite').exists():
            sp.run(['npm', 'ci', '--no-audit', '--no-fund'], cwd=work, check=True)
    sp.run(['./mvnw', '-q', '-DskipTests', 'package'], check=True)
    sp.run(['npm', 'run', 'build'], cwd='admin-web', check=True)
    sp.run(['npm', 'run', 'preview'], cwd='miniapp', check=True, env={
        **os.environ, 'VITE_MONO_LOCAL':'1', 'VITE_CAMERA_STUDIO':'1',
        'VITE_API_BASE':f"http://{host}:{ports['member']}",
        'VITE_MONO_ENTRANCES':json.dumps({'1':'MONO_DEMO_ENTRY'})})


def run(tmp, log):
    for port in ports.values():
        with socket.socket() as probe:
            probe.bind((host, port))
    if os.environ.get('MONO_SKIP_BUILD') != '1':
        build()
    key = secrets.token_hex(32)
    password = secrets.token_hex(6)
    hashed = sp.check_output(['htpasswd', '-niBC', '10', 'studio'], input=password+'\n', text=True).strip().split(':')[1]
    db_password = secrets.token_hex(20)
    super_pass = tmp/'init.secret'
    super_pass.write_text(secrets.token_hex(30))
    sp.run(['initdb','-D',str(tmp/'pg'),'-U','mono','--auth-local=trust','--auth-host=scram-sha-256',
            '--pwfile='+str(super_pass),'--locale=C','-E','UTF8'],check=True,stdout=log,stderr=log)
    super_pass.unlink()
    wait_for(launch(['postgres','-D',str(tmp/'pg'),'-k',str(tmp),'-h',host,
                     '-p',str(ports['postgres'])],tmp,log),ports['postgres'])
    db = ['psql','-X','-q','-v','ON_ERROR_STOP=1','-U','mono','-h',str(tmp),'-p',str(ports['postgres']),'-d','postgres']
    schema = Path('database/schema.sql').read_text()
    grants = Path('database/app_privileges.sql').read_text()
    sql = f"""
      {schema}
      {grants}
      CREATE USER studio_app PASSWORD '{db_password}';
      GRANT gym_app TO studio_app;
      INSERT INTO merchant(name) VALUES('MONO');
      INSERT INTO admin_user(merchant_id,username,password_hash,role,permissions)
        VALUES(1,'studio','{hashed}','ADMIN',jsonb_build_array());
      INSERT INTO store(merchant_id,name,address,images,open_time,close_time,capacity,is_24h)
        VALUES(1,'MONO · 湖畔店','本机演示',jsonb_build_array(),'00:00:00','00:00:00',12,true);
      INSERT INTO device(merchant_id,store_id,name,device_type,direction,provider,provider_account_ref,
        provider_device_id,scan_code,capabilities,online_status) VALUES
        (1,1,'正门','LOCK','ENTRY','MOCK','demo','gate','MONO_DEMO_ENTRY',jsonb_build_object('remoteOpen',true),'ONLINE'),
        (1,1,'训练区','CAMERA','INDOOR','MOCK','demo','cam',NULL,jsonb_build_object(),'ONLINE'),
        (1,1,'主灯','LIGHT','ENVIRONMENT','MOCK','demo','light',NULL,jsonb_build_object('switch',true),'ONLINE');
    """
    sp.run(db,input=sql,text=True,check=True,stderr=log)
    java = Path(os.environ['JAVA_HOME'])/'bin/java'
    jar = next((ROOT/'backend/target').glob('backend-*.jar'))
    wait_for(launch([java,'-jar',jar],tmp,log,SPRING_PROFILES_ACTIVE='mock-demo',
                    DEV_AUTH_ENABLED='true',DEV_AUTH_KEY=key,APP_STUDIO_ENABLED='true',APP_STUDIO_PROTOCOL='true',
                    APP_STUDIO_PIN_KEY=secrets.token_hex(32),
                    JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode(),
                    DB_URL=f"jdbc:postgresql://{host}:{ports['postgres']}/postgres",
                    DB_USERNAME='studio_app',DB_PASSWORD=db_password,
                    SERVER_ADDRESS=host,PORT=str(ports['api'])),ports['api'])
    wait_for(launch(['node','node_modules/vite/bin/vite.js','preview','--host',host,'--port',str(ports['admin']),'--strictPort'],
                    'admin-web',log,API_TARGET=f"http://{host}:{ports['api']}"),ports['admin'])
    wait_for(launch(['node','local.mjs'],'miniapp',log,DEV_AUTH_KEY=key,
                    MONO_LOCAL_PORT=str(ports['member']),MONO_API_PORT=str(ports['api'])),ports['member'])
    # Start a fresh first slot just after launch, so the class needn't wait until the next hour.
    seed = """
        INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent)
        SELECT 1,1,base+i*INTERVAL '1 hour',base+(i+1)*INTERVAL '1 hour',12,1000
        FROM (SELECT (clock_timestamp() AT TIME ZONE 'UTC')+INTERVAL '100 seconds' AS base) t,
        generate_series(0,5) AS i;
    """
    sp.run(db,input=seed,text=True,check=True,stderr=log)

    def refresh_unused_slots():
        sql = """
            BEGIN;
            SELECT id FROM store_slot WHERE id BETWEEN 1 AND 6 ORDER BY id FOR UPDATE;
            UPDATE store_slot SET
                start_at=statement_timestamp() AT TIME ZONE 'UTC' + INTERVAL '100 seconds' + (id-1)*INTERVAL '1 hour',
                end_at=statement_timestamp() AT TIME ZONE 'UTC' + INTERVAL '100 seconds' + id*INTERVAL '1 hour'
            WHERE id BETWEEN 1 AND 6 AND reserved_count=0 AND NOT EXISTS
              (SELECT 1 FROM booking_order WHERE slot_id BETWEEN 1 AND 6);
            COMMIT;
        """
        sp.run(db,input=sql,text=True,stdout=log,stderr=log,check=True)

    credentials=Path(os.environ.get('MONO_CREDENTIAL_FILE',str(tmp/'login.txt')))
    with open(os.open(credentials,os.O_CREAT|os.O_TRUNC|os.O_WRONLY,0o600),'w') as info:
        info.write(f"仅本机测试，本次启动有效。\n商家 http://{host}:{ports['admin']}/\n账号 studio\n密码 {password}\n顾客 http://{host}:{ports['member']}/\n")
    print(f"本机测试账号见 {credentials}",flush=True)
    print(f"顾客 http://{host}:{ports['member']}/  首场错过后可刷新重选。Ctrl+C 关闭并清空本次演示。",flush=True)
    next_check = time.monotonic() + 100
    while all(child.poll() is None for child in children):
        if time.monotonic() >= next_check:
            refresh_unused_slots()
            next_check = time.monotonic() + 100
        time.sleep(1)
    raise RuntimeError('演示服务意外停止')


if __name__ == '__main__':
    os.environ['PATH'] = '/opt/homebrew/opt/postgresql@17/bin:'+os.environ['PATH']
    os.environ['JAVA_HOME'] = os.getenv('JAVA_HOME') or sp.check_output(['/usr/libexec/java_home','-v','21'],text=True).strip()
    signal.signal(signal.SIGTERM,lambda *_:exit(0))
    with tempfile.TemporaryDirectory(prefix='mono-',dir='/tmp') as directory, tempfile.TemporaryFile() as log:
        try:
            run(Path(directory), log)
        except KeyboardInterrupt:
            pass
        except Exception:
            log.seek(0)
            print(log.read().decode(errors='replace')[-1400:])
            raise
        finally:
            for proc in reversed(children):
                if proc.poll() is None:
                    proc.terminate()
                    try:
                        proc.wait(timeout=10)
                    except sp.TimeoutExpired:
                        proc.kill()
                        proc.wait()
