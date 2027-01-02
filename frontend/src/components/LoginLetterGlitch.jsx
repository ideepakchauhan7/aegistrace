import LetterGlitch from './LetterGlitch'

const glyphs = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!@#$%&*+-=[]{}<>?/'
const fallbackLines = Array.from({ length: 18 }, (_, row) =>
  Array.from({ length: 96 }, (_, column) => glyphs[(row * 37 + column * 23 + row * column * 7) % glyphs.length]).join(''))

export default function LoginLetterGlitch() {
  return <div className="auth-letter" aria-hidden="true">
    <div className="auth-letter-fallback">
      {fallbackLines.map((line, index) => <span key={index}>{line}</span>)}
    </div>
    <LetterGlitch
      glitchColors={['#ff5e1f', '#ffffff']}
      baseColor="#ffffff"
      baseOpacity={1}
      density={1}
      backgroundColor="#262626"
      glitchAmount={0.5}
      speed={1}
      flow={0}
      intro={false}
      clickEffect="tear"
    />
  </div>
}
