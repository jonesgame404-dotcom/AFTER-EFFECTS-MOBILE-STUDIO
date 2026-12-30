import { useEffect, useState } from 'react';
import { speakTuned, voicesFor, type PhoneVoice } from '../lib/air';

/**
 * The phone's real text-to-speech voices for the chosen language, so the user can hear and
 * remember a particular one (e.g. a natural female English-India voice). Voices that need the
 * internet are marked; the picked name is saved by UltronPage and passed to every speak call.
 */
export function PhoneVoicePicker({ lang, value, onChange }: { lang: string; value: string; onChange: (v: string) => void }) {
  const [voices, setVoices] = useState<PhoneVoice[]>([]);
  const [state, setState] = useState<'loading' | 'ready' | 'none' | 'failed'>('loading');
  const [trying, setTrying] = useState(false);

  useEffect(() => {
    let alive = true;
    setState('loading');
    voicesFor(lang)
      .then(({ voices }) => {
        if (!alive) return;
        setVoices(voices);
        setState(voices.length ? 'ready' : 'none');
      })
      .catch(() => alive && setState('failed'));
    return () => {
      alive = false;
    };
  }, [lang]);

  const tryVoice = (name: string) => {
    setTrying(true);
    speakTuned({ text: lang === 'hi-IN' ? 'नमस्ते, मैं आपकी सहायक हूँ।' : lang === 'kn-IN' ? 'ನಮಸ್ಕಾರ, ನಾನು ನಿಮ್ಮ ಸಹಾಯಕಿ.' : 'Hello, I am your assistant.', lang, male: false, voice: name || undefined, pitch: 1, volume: 1, rate: 1 })
      .catch(() => undefined)
      .finally(() => setTrying(false));
  };

  if (state === 'loading') return <p className="jv-hint">Looking for the phone’s voices…</p>;
  if (state === 'failed' || state === 'none')
    return (
      <p className="jv-hint">
        {state === 'failed'
          ? 'Couldn’t read the phone’s voices. Android’s default voice will be used.'
          : `No ${lang} voice is installed on this phone. Add one in Android Settings, Text-to-speech, or the default voice will be used.`}
      </p>
    );

  const female = voices.filter((v) => v.male === false);
  const shown = female.length ? female : voices; // prefer female voices for the assistant
  return (
    <>
      <label>
        Voice
        <select value={value} onChange={(e) => onChange(e.target.value)}>
          <option value="">Auto (best female voice for {lang})</option>
          {shown.map((v) => (
            <option key={v.name} value={v.name}>
              {v.display} {v.offline ? '' : '(internet)'}
            </option>
          ))}
        </select>
      </label>
      <button type="button" className="jv-reset" disabled={trying} onClick={() => tryVoice(value)}>
        {trying ? 'Speaking…' : 'Hear this voice'}
      </button>
      <p className="jv-hint">The chosen voice is remembered and used every time the assistant speaks.</p>
    </>
  );
}
