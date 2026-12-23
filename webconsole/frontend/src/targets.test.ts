import { classCandidates, toShortMethod } from './targets'

describe('targets', () => {
  it('フレームワークのクラスを後ろに回し、重複を除く', () => {
    const r = classCandidates([
      { beanName: 'a', className: 'org.springframework.Foo' },
      { beanName: 'b', className: 'app.Svc' },
      { beanName: 'c', className: 'app.Svc' },
      { beanName: 'd', className: 'app.Other' },
    ])
    expect(r.map((b) => b.className)).toEqual(['app.Svc', 'app.Other', 'org.springframework.Foo'])
  })

  it('正規の表記を単純名にする', () => {
    expect(toShortMethod('f(java.lang.String[],a.b.Outer$Inner,int)')).toBe('f(String[],Inner,int)')
  })
})
