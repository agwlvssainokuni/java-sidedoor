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

import { addHistory, clearHistory, HISTORY_LIMIT, loadHistory, markFailure, scriptPreview } from './history'
import type { HistoryEntry } from './history'

const e = (n: number, script = 's'): HistoryEntry => ({
  className: 'a.B',
  method: `m${n}()`,
  beanName: '',
  script,
  at: n,
})

describe('history', () => {
  it('新しい順に保持し、20件を超えたら古いものを捨てる', () => {
    let list: HistoryEntry[] = []
    for (let i = 0; i < 25; i++) list = addHistory(list, e(i))
    expect(list).toHaveLength(HISTORY_LIMIT)
    expect(list[0]!.at).toBe(24)
    expect(loadHistory()).toEqual(list)
  })

  it('直前と同じ内容は重複させない', () => {
    let list = addHistory([], e(1))
    list = addHistory(list, { ...e(1), at: 99 })
    expect(list).toHaveLength(1)
    expect(list[0]!.at).toBe(99)
    list = addHistory(list, e(2))
    list = addHistory(list, e(1))
    expect(list).toHaveLength(3)
  })

  it('壊れたデータは空として扱い、不正な要素は捨てる', () => {
    localStorage.setItem('sidedoor.history', '{broken')
    expect(loadHistory()).toEqual([])
    localStorage.setItem('sidedoor.history', JSON.stringify([e(1), { className: 1 }, null]))
    expect(loadHistory()).toEqual([e(1)])
  })

  it('localStorage が使えなくても動く', () => {
    const spy = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('denied')
    })
    const set = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('denied')
    })
    expect(loadHistory()).toEqual([])
    expect(addHistory([], e(1))).toHaveLength(1)
    spy.mockRestore()
    set.mockRestore()
  })

  it('消去できる', () => {
    addHistory([], e(1))
    expect(clearHistory()).toEqual([])
    expect(loadHistory()).toEqual([])
  })
})

describe('markFailure', () => {
  const failures = (l: HistoryEntry[]) => l.map((x) => [x.at, x.failure])

  it('その呼出しだけに印を付けて保存する。同じ内容をもう一度実行すると、印は消える', () => {
    let list = addHistory(addHistory([], e(1)), e(2))
    list = markFailure(list, e(1), 'THREW')
    expect(failures(list)).toEqual([[2, undefined], [1, 'THREW']])
    list = markFailure(list, e(2), 'ERROR')
    expect(failures(loadHistory())).toEqual([[2, 'ERROR'], [1, 'THREW']])
    list = addHistory(list, { ...e(2), at: 3 })
    expect(failures(list)).toEqual([[3, undefined], [1, 'THREW']])
    // 前の実行の結果が遅れて届いても、新しい実行には付けない。
    expect(failures(markFailure(list, e(2), 'ERROR'))).toEqual([[3, undefined], [1, 'THREW']])
  })

  it('待っている間に別のタブが足しても失わず、消去していれば戻さない', () => {
    const mine = addHistory([], e(1))
    localStorage.setItem('sidedoor.history', JSON.stringify([e(2), e(1)]))
    expect(failures(markFailure(mine, e(1), 'ERROR'))).toEqual([[2, undefined], [1, 'ERROR']])
    clearHistory()
    expect(markFailure([], e(1), 'ERROR')).toEqual([])
    expect(loadHistory()).toEqual([])
  })

  it('保存できない環境でも、手元の履歴に印を付ける', () => {
    const get = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('denied')
    })
    expect(failures(markFailure([e(1)], e(1), 'THREW'))).toEqual([[1, 'THREW']])
    get.mockRestore()
  })
})

describe('scriptPreview', () => {
  it('1行のスクリプトはそのまま示す', () => {
    expect(scriptPreview("['A-001', 3]")).toBe("['A-001', 3]")
  })

  it('コメントだけの行を除き、改行と空白をまとめる', () => {
    expect(scriptPreview("// 入れ子の record も作れる。\nconst a = {\r\n  val1: 1,\n};\n  // 並び\n[a,\ta]\n")).toBe('const a = { val1: 1, }; [a, a]')
  })

  it('文字列の中の // は残す', () => {
    expect(scriptPreview("'http://localhost/'")).toBe("'http://localhost/'")
  })

  it('値がなければ、引数なしと示す', () => {
    for (const s of ['', ' \n ', '// 引数のないメソッドは、値のないスクリプトで呼び出す。\n']) {
      expect(scriptPreview(s)).toBe('(引数なし)')
    }
  })

  it('長ければ、サロゲートペアの途中で切らずに省く', () => {
    expect(scriptPreview('あ'.repeat(120))).toBe('あ'.repeat(120))
    expect(scriptPreview('𠮷'.repeat(121))).toBe(`${'𠮷'.repeat(120)}…`)
  })
})

describe('複数のタブ', () => {
  it('保存の直前に読み直して、別のタブの履歴を失わない', () => {
    const mine = addHistory([], e(1))
    // 別のタブが追加した
    localStorage.setItem('sidedoor.history', JSON.stringify([e(2), e(1)]))
    const next = addHistory(mine, e(3))
    expect(next.map((x) => x.at)).toEqual([3, 2, 1])
    expect(loadHistory().map((x) => x.at)).toEqual([3, 2, 1])
  })

  it('別のタブが消去していれば、消去した状態へ足す', () => {
    const mine = addHistory([], e(1))
    localStorage.removeItem('sidedoor.history')
    expect(addHistory(mine, e(2)).map((x) => x.at)).toEqual([2])
  })

  it('保存が壊れていれば、手元の履歴へ足す', () => {
    const mine = addHistory([], e(1))
    localStorage.setItem('sidedoor.history', '{broken')
    expect(addHistory(mine, e(2)).map((x) => x.at)).toEqual([2, 1])
  })
})
