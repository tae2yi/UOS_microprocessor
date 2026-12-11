#!/usr/bin/env python3
"""Share the board's VERSUS web server on the Wi-Fi when the board itself has no Wi-Fi (docs/multiplayer.md §7).

The board stays on USB; the laptop joins the phone hotspot and passes every TCP connection through:

    phone browser --Wi-Fi--> laptop 0.0.0.0:8080 --this script--> 127.0.0.1:18080 --adb (USB)--> board :8080

Steps:
    adb forward tcp:18080 tcp:8080        # laptop 127.0.0.1:18080 -> board port 8080 (use the port the board shows)
    py tools/lan_bridge.py                # or: py tools/lan_bridge.py --adb  (runs the adb forward for you)

then open http://<laptop LAN IP>:8080 on the phone (the addresses are printed at start).

Options: --port 8080 (listen port)  --host 0.0.0.0  --to-host 127.0.0.1  --to-port 18080
         --adb [--board-port 8080] (run "adb forward tcp:<to-port> tcp:<board-port>" first)  -v (log each connection)
Plain byte pipe, one thread pair per connection, no timeouts after connecting: long-lived Server-Sent Events
streams (/api/stream) pass through untouched. Stdlib only.
Windows: when the firewall asks, allow Python on private networks, or the phone cannot connect.
"""
import argparse
import socket
import subprocess
import sys
import threading
import time

LOCK = threading.Lock()
PRINT_LOCK = threading.Lock()
OPEN = [0]
SEEN = set()
VERBOSE = False


def lan_ips():
    """This machine's IPv4 addresses that a phone on the same network could use (hotspot-looking ones first)."""
    ips = []

    def add(ip):
        if ip and not ip.startswith(('127.', '169.254.', '0.')) and ip not in ips:
            ips.append(ip)
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            add(info[4][0])
    except OSError:
        pass
    for probe in ('192.168.255.255', '10.255.255.255', '172.31.255.255'):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect((probe, 9))           # UDP connect sends nothing; it only picks the outgoing interface
            add(s.getsockname()[0])
        except OSError:
            pass
        finally:
            s.close()
    rank = lambda ip: (0 if ip.startswith(('192.168.', '172.20.10.')) else 1 if ip.startswith('10.') else 2, ip)
    return sorted(ips, key=rank)


def log(msg):
    with PRINT_LOCK:                         # one line at a time from many connection threads
        sys.stdout.write(time.strftime('%H:%M:%S ') + msg + '\n')
        sys.stdout.flush()


def pipe(src, dst):
    """Copy src -> dst until src closes, then half-close dst so the other side sees the end."""
    try:
        while True:
            data = src.recv(65536)
            if not data:
                break
            dst.sendall(data)
    except OSError:
        pass
    finally:
        try:
            dst.shutdown(socket.SHUT_WR)
        except OSError:
            pass


def bad_gateway(client, args, err):
    body = ('Silent Dial LAN bridge: cannot reach the board at %s:%d (%s).\n'
            'Is the board plugged in and running? Run: adb forward tcp:%d tcp:8080\n'
            % (args.to_host, args.to_port, err, args.to_port)).encode('utf-8')
    try:
        client.settimeout(0.5)
        try:
            client.recv(65536)              # read the request first so closing does not reset the connection
        except OSError:
            pass
        client.sendall(b'HTTP/1.0 502 Bad Gateway\r\nContent-Type: text/plain; charset=utf-8\r\n'
                       b'Cache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\n'
                       b'Content-Length: ' + str(len(body)).encode() + b'\r\nConnection: close\r\n\r\n' + body)
        client.shutdown(socket.SHUT_WR)
    except OSError:
        pass


def handle(client, addr, args):
    ip = addr[0]
    with LOCK:
        if ip not in SEEN:
            SEEN.add(ip)
            log('new client %s' % ip)
    try:
        up = socket.create_connection((args.to_host, args.to_port), timeout=5)
    except OSError as e:
        log('board not reachable at %s:%d (%s)' % (args.to_host, args.to_port, e.strerror or e))
        bad_gateway(client, args, e.strerror or e)
        client.close()
        return
    with LOCK:
        OPEN[0] += 1
        n = OPEN[0]
    if VERBOSE:
        log('%s:%d connected (%d open)' % (ip, addr[1], n))
    try:
        for s in (client, up):
            s.settimeout(None)               # SSE streams stay open for minutes
            s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        back = threading.Thread(target=pipe, args=(up, client), daemon=True)
        back.start()
        pipe(client, up)
        back.join()
    finally:
        for s in (client, up):
            try:
                s.close()
            except OSError:
                pass
        with LOCK:
            OPEN[0] -= 1
            n = OPEN[0]
        if VERBOSE:
            log('%s:%d closed (%d open)' % (ip, addr[1], n))


def probe(args):
    try:
        socket.create_connection((args.to_host, args.to_port), timeout=2).close()
        return True
    except OSError:
        return False


def main():
    global VERBOSE
    ap = argparse.ArgumentParser(description='Forward a LAN port to the board web server over adb (docs/multiplayer.md §7).')
    ap.add_argument('--port', type=int, default=8080, help='port to listen on (default 8080)')
    ap.add_argument('--host', default='0.0.0.0', help='address to listen on (default 0.0.0.0 = every network)')
    ap.add_argument('--to-host', default='127.0.0.1', help='where the board is reachable (default 127.0.0.1)')
    ap.add_argument('--to-port', type=int, default=18080, help='port of the adb forward (default 18080)')
    ap.add_argument('--adb', action='store_true', help='run "adb forward tcp:TO_PORT tcp:BOARD_PORT" first')
    ap.add_argument('--board-port', type=int, default=8080, help='board web server port for --adb (default 8080)')
    ap.add_argument('-v', '--verbose', action='store_true', help='log every connection')
    args = ap.parse_args()
    VERBOSE = args.verbose

    if args.adb:
        cmd = ['adb', 'forward', 'tcp:%d' % args.to_port, 'tcp:%d' % args.board_port]
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=15)
            print('%s -> %s' % (' '.join(cmd), (r.stdout + r.stderr).strip() or 'ok (exit %d)' % r.returncode))
        except (OSError, subprocess.TimeoutExpired) as e:
            print('could not run %s: %s' % (' '.join(cmd), e))

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    if hasattr(socket, 'SO_EXCLUSIVEADDRUSE'):
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)   # Windows: refuse a port already in use
    else:
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        srv.bind((args.host, args.port))
    except OSError as e:
        sys.exit('cannot listen on %s:%d (%s)' % (args.host, args.port, e.strerror or e))
    srv.listen(64)
    srv.settimeout(1.0)                      # so Ctrl+C works on Windows

    print('Silent Dial LAN bridge  %s:%d  ->  %s:%d' % (args.host, args.port, args.to_host, args.to_port))
    if args.host in ('0.0.0.0', ''):
        ips = lan_ips()
        for ip in ips:
            print('  open on the phone: http://%s:%d' % (ip, args.port))
        if not ips:
            print('  (no LAN address found - is this PC on the hotspot?)')
    else:
        print('  open: http://%s:%d' % (args.host, args.port))
    if probe(args):
        print('  board answers at %s:%d' % (args.to_host, args.to_port))
    else:
        print('  board NOT reachable at %s:%d yet - run: adb forward tcp:%d tcp:%d'
              % (args.to_host, args.to_port, args.to_port, args.board_port))
    print('Ctrl+C to stop.', flush=True)

    try:
        while True:
            try:
                client, addr = srv.accept()
            except socket.timeout:
                continue
            threading.Thread(target=handle, args=(client, addr, args), daemon=True).start()
    except KeyboardInterrupt:
        pass
    finally:
        srv.close()
        print('stopped.')


if __name__ == '__main__':
    main()
