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

import { copyFileSync, existsSync, mkdirSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..')
const JARS = {
  demo: 'demo/build/libs/java-sidedoor-demo.jar',
  console: 'webconsole/build/libs/java-sidedoor-webconsole.jar',
  cli: 'cli/build/libs/java-sidedoor-cli.jar',
}

/** jar を一時ディレクトリへコピーする(テスト中の再ビルドの影響を避ける)。 */
export default function globalSetup() {
  const missing = Object.values(JARS).filter((p) => !existsSync(path.join(root, p)))
  if (missing.length > 0) {
    throw new Error(`jar が見つかりません: ${missing.join(', ')}\nリポジトリのルートで ./gradlew build を実行してください。`)
  }
  const dir = mkdtempSync(path.join(tmpdir(), 'sidedoor-e2e-'))
  for (const [name, p] of Object.entries(JARS)) {
    copyFileSync(path.join(root, p), path.join(dir, `${name}.jar`))
  }
  mkdirSync(path.join(dir, 'work'))
  process.env.E2E_JAR_DIR = dir
  return () => rmSync(dir, { recursive: true, force: true })
}
