import { addHistory, clearHistory, HISTORY_LIMIT, loadHistory } from './history'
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
