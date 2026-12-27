/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import { spawn, type ChildProcess } from 'node:child_process'
import net from 'node:net'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

export const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..')
const jarDir = () => {
  const d = process.env.E2E_JAR_DIR
  if (!d) throw new Error('E2E_JAR_DIR が未設定です(globalSetup が実行されていません)')
  return d
}

/** 子プロセスの環境変数。開発者のシェルの SIDEDOOR_* は継承しない。 */
function baseEnv(extra: Record<string, string>): Record<string, string> {
  const env: Record<string, string> = {}
  for (const k of ['PATH', 'HOME', 'JAVA_HOME', 'LANG', 'TMPDIR']) {
    if (process.env[k] !== undefined) env[k] = process.env[k]!
  }
  return { ...env, ...extra }
}

async function freePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const s = net.createServer()
    s.once('error', reject)
    s.listen(0, '127.0.0.1', () => {
      const { port } = s.address() as net.AddressInfo
      s.close(() => resolve(port))
    })
  })
}

const running = new Set<Proc>()
// 異常終了しても java プロセスを残さない(最後の砦)。
process.on('exit', () => running.forEach((p) => p.child.kill('SIGKILL')))

export class Proc {
  log = ''
  exited = false
  constructor(public name: string, public child: ChildProcess) {
    const add = (b: Buffer) => (this.log += b.toString())
    child.stdout?.on('data', add)
    child.stderr?.on('data', add)
    child.on('exit', () => (this.exited = true))
    running.add(this)
  }

  async stop() {
    running.delete(this)
    if (this.exited) return
    const done = new Promise<void>((r) => this.child.once('exit', () => r()))
    this.child.kill('SIGTERM')
    const timer = setTimeout(() => this.child.kill('SIGKILL'), 10_000)
    await done
    clearTimeout(timer)
  }
}

/** HTTP の応答が返るまで待つ(ステータスは問わない)。プロセスが先に終わったらログ付きで失敗する。 */
async function waitReady(p: Proc, url: string) {
  const deadline = Date.now() + 60_000
  while (Date.now() < deadline) {
    if (p.exited) break
    try {
      await fetch(url, { signal: AbortSignal.timeout(2000) })
      return
    } catch {
      await new Promise((r) => setTimeout(r, 200))
    }
  }
  const alive = !p.exited
  await p.stop()
  throw new Error(`${p.name} が起動しませんでした${alive ? '(時間切れ)' : '(プロセスが終了)'}。ログ:\n${p.log}`)
}

async function startJar(name: 'demo' | 'console', port: number, cwd: string, env: Record<string, string>, args: string[]) {
  const jar = path.join(jarDir(), `${name}.jar`)
  // freePort で調べたのと同じ 127.0.0.1 だけで待ち受けさせる。全アドレスで待ち受けると、起動までに別のプロセスが
  // 127.0.0.1 の同じポートを使い始めても起動でき、要求がそのプロセスに届いてしまう。
  const child = spawn('java', ['-jar', jar, '--server.address=127.0.0.1', `--server.port=${port}`, ...args], {
    cwd,
    env: baseEnv(env),
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  const p = new Proc(name, child)
  child.on('error', (e) => (p.log += `spawn error: ${e}\n`))
  return p
}

export interface StackOptions {
  /** 対象アプリ(demo)の共有キー */
  demoKey?: string
  /** webconsole が中継時に付ける共有キー */
  consoleKey?: string
  /** CLI が使う共有キー */
  cliKey?: string
  /** webconsole を起動するか(既定 true) */
  console?: boolean
  /** webconsole の Basic 認証の利用者 */
  users?: { username: string; password: string }[]
  /** 起動時のスタブ一括登録 */
  loader?: boolean
}

export interface CliResult {
  code: number | null
  stdout: string
  stderr: string
}

/** jar を、終わるまで動かす。60秒で終わらなければ止める(終了コードは null)。 */
function runJar(name: 'cli' | 'console', args: string[], cwd: string, env: Record<string, string>): Promise<CliResult> {
  const child = spawn('java', ['-jar', path.join(jarDir(), `${name}.jar`), ...args], {
    cwd,
    env: baseEnv(env),
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  const proc = new Proc(name, child)
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => child.kill('SIGKILL'), 60_000)
    let stdout = ''
    let stderr = ''
    child.stdout!.on('data', (b) => (stdout += b))
    child.stderr!.on('data', (b) => (stderr += b))
    child.on('error', reject)
    child.on('close', (code) => {
      clearTimeout(timer)
      running.delete(proc)
      resolve({ code, stdout, stderr })
    })
  })
}

/** サーバを起動せずに終わる引数(--help、--version)で、Web コンソールを動かす。 */
export const runConsole = (args: string[]) => runJar('console', args, path.join(jarDir(), 'work'), {})

export class Stack {
  demo!: Proc
  console?: Proc
  demoUrl!: string
  consoleUrl!: string
  constructor(public opts: StackOptions) {}

  /** demo への直接の要求。共有キーは demoKey を付ける(withKey=false で付けない)。 */
  demoFetch(p: string, init: RequestInit & { withKey?: boolean } = {}) {
    const headers = new Headers(init.headers)
    if (this.opts.demoKey && init.withKey !== false) headers.set('X-Sidedoor-Api-Key', this.opts.demoKey)
    return fetch(this.demoUrl + p, { ...init, headers })
  }

  /** スタブの全解除(テストごとの独立のため)。 */
  async clearStubs() {
    const r = await this.demoFetch('/sidedoor/v1/stubs', { method: 'DELETE' })
    if (!r.ok) throw new Error(`スタブの全解除に失敗: ${r.status}`)
  }

  /** 記録の ON/OFF を切り替える。 */
  async setRecording(enabled: boolean) {
    const r = await this.demoFetch('/sidedoor/v1/recording', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled }),
    })
    if (!r.ok) throw new Error(`記録の切替えに失敗: ${r.status}`)
  }

  /** 記録を消してから、記録を始める。 */
  async startRecording() {
    const r = await this.demoFetch('/sidedoor/v1/records', { method: 'DELETE' })
    if (!r.ok) throw new Error(`記録の削除に失敗: ${r.status}`)
    await this.setRecording(true)
  }

  /** スタブを登録する。失敗したらその場で例外にする。 */
  async putStub(className: string, method: string, script: string) {
    const target = new URLSearchParams({ className, method })
    const r = await this.demoFetch(`/sidedoor/v1/stub?${target}`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script }),
    })
    if (!r.ok) throw new Error(`スタブの登録に失敗: ${className}#${method} ${r.status}`)
  }

  /** CLI を実プロセスで実行する(リポジトリのルートで)。 */
  runCli(args: string[], o: { url?: string; key?: string | null } = {}): Promise<CliResult> {
    const key = o.key === undefined ? this.opts.cliKey : (o.key ?? undefined)
    return runJar('cli', ['--url', o.url ?? this.demoUrl, ...args], root, key ? { SIDEDOOR_API_KEY: key } : {})
  }

  async stopDemo() {
    await this.demo.stop()
  }

  /** demo を同じポートで起動し直す。スタブと記録は消え、記録の番号は1から振り直される(id は重ならない)。 */
  async restartDemo() {
    await this.demo.stop()
    this.demo = await startDemo(this)
    await waitReady(this.demo, `${this.demoUrl}/sidedoor/v1/beans`)
  }

  async stop() {
    await Promise.all([this.console?.stop(), this.demo?.stop()])
  }
}

function startDemo(s: Stack) {
  const env: Record<string, string> = s.opts.demoKey ? { SIDEDOOR_API_KEY: s.opts.demoKey } : {}
  const args = s.opts.loader ? ['--demo.stub-loader.enabled=true'] : []
  return startJar('demo', Number(new URL(s.demoUrl).port), path.join(root, 'demo'), env, args)
}

/** 構成に必要なプロセスだけを起動する。失敗時は起動済みのものも止める。 */
export async function startStack(opts: StackOptions): Promise<Stack> {
  const s = new Stack(opts)
  s.demoUrl = `http://127.0.0.1:${await freePort()}`
  try {
    s.demo = await startDemo(s)
    const ready = [waitReady(s.demo, `${s.demoUrl}/sidedoor/v1/beans`)]
    if (opts.console !== false) {
      const port = await freePort()
      s.consoleUrl = `http://127.0.0.1:${port}`
      const env: Record<string, string> = { SIDEDOOR_CONSOLE_BACKENDURL: s.demoUrl }
      if (opts.consoleKey) env.SIDEDOOR_API_KEY = opts.consoleKey
      const args = (opts.users ?? []).flatMap((u, i) => [
        `--sidedoor.console.users[${i}].username=${u.username}`,
        `--sidedoor.console.users[${i}].password=${u.password}`,
      ])
      s.console = await startJar('console', port, path.join(jarDir(), 'work'), env, args)
      ready.push(waitReady(s.console, `${s.consoleUrl}/`))
    }
    await Promise.all(ready)
    return s
  } catch (e) {
    await s.stop()
    throw e
  }
}
