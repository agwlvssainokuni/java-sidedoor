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

import { buildScriptFile, hasBeanComment, scriptFileName, stubArchiveFileName } from './scriptFile'

describe('scriptFile', () => {
  it('Bean を選んでいれば先頭に @bean を付ける', () => {
    expect(buildScriptFile('[1, 2]', 'sampleService')).toBe('// @bean: sampleService\n[1, 2]')
  })

  it('Bean が自動なら付けない', () => {
    expect(buildScriptFile('[1, 2]', '')).toBe('[1, 2]')
  })

  it('先頭のコメントに既にあれば付けない', () => {
    const s = '// メモ\n\n// @bean: other\n[1]'
    expect(hasBeanComment(s)).toBe(true)
    expect(buildScriptFile(s, 'sampleService')).toBe(s)
  })

  it('コードの後ろにある @bean は指定とみなさない', () => {
    const s = '[1]\n// @bean: other'
    expect(hasBeanComment(s)).toBe(false)
    expect(buildScriptFile(s, 'x')).toBe('// @bean: x\n' + s)
  })

  it('ファイル名は shortMethod に .js を付ける', () => {
    expect(scriptFileName('toBeStubbed1(Integer,Integer)')).toBe('toBeStubbed1(Integer,Integer).js')
  })
})

describe('空の @bean', () => {
  it('名前が空の指定は指定とみなさず、選んだ Bean を付ける(cli の判定と同じ)', () => {
    expect(hasBeanComment('// @bean:\n[1]')).toBe(false)
    expect(hasBeanComment('// @bean:   \n[1]')).toBe(false)
    expect(buildScriptFile('// @bean:\n[1]', 'sampleService')).toBe('// @bean: sampleService\n// @bean:\n[1]')
  })

  it('コロンの前に空白がある書き方は指定とみなさない(cli と同じ)', () => {
    expect(hasBeanComment('// @bean : x\n[1]')).toBe(false)
  })

  it('名前があれば、後続のコメントを読み進めて見つける', () => {
    expect(hasBeanComment('// @bean:\n// @bean: x\n[1]')).toBe(true)
  })
})

describe('stubArchiveFileName', () => {
  it('現地時刻を yyyyMMdd-HHmmss で付ける', () => {
    expect(stubArchiveFileName(new Date(2026, 11, 26, 9, 5, 7))).toBe('sidedoor-stubs-20261226-090507.zip')
  })
})
