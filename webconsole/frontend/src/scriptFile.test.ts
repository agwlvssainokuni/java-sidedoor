import { buildScriptFile, hasBeanComment, scriptFileName } from './scriptFile'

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
