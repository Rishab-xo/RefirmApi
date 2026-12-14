import { readFileSync } from 'node:fs';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';
import { describe, expect, it } from 'vitest';
import { rioActionFor } from './behavior';
import { createRioMotion, type RioAction } from './motion';

async function setup() {
  const bytes = readFileSync(new URL('../../../../public/rio.glb', import.meta.url));
  const { scene } = await new GLTFLoader().parseAsync(new Uint8Array(bytes).buffer, '');
  const motion = createRioMotion(scene);
  const root = scene.getObjectByName('Root')!;
  function advance(frames: number) {
    const finished: RioAction[] = [];
    for (let i = 0; i < frames; i++) {
      const event = motion.update(1 / 30, 0, 0, true);
      if (event) finished.push(event);
    }
    return finished;
  }
  return { advance, root, play: motion.play };
}

describe('Rio with the shipped GLB', () => {
  it('completes each one-shot once, including deliberate replays', async () => {
    const { play, advance } = await setup();
    for (const action of ['wave', 'jump', 'jump', 'talk'] as const) {
      play(action);
      expect(advance(120)).toEqual([action]);
    }
  });
  it('cancels interrupted gestures and keeps persistent actions active', async () => {
    const { play, advance } = await setup();
    for (const action of [
      'wave',
      'talk',
      'jump',
      'idle',
      'walk',
      'read',
      'listen',
      'think',
      'sleep',
      'found',
      'point',
    ] as const) {
      play(action);
      expect(advance(5)).toEqual([]);
    }
    expect(advance(150)).toEqual([]);
  });
  it('blends a midair replay and a walking interruption without snapping to center', async () => {
    const { root, play, advance } = await setup();
    play('jump');
    advance(12);
    const height = root.position.y;
    expect(height).toBeGreaterThan(0.15);
    play('jump');
    advance(1);
    expect(Math.abs(root.position.y - height)).toBeLessThan(0.05);
    play('walk');
    advance(28);
    expect(root.position.x).toBeGreaterThan(0.4);
    play('read');
    expect(advance(1)).toEqual([]);
    expect(root.position.x).toBeGreaterThan(0.2);
    expect(advance(90)).toEqual([]);
  });
});

it('prioritizes actual work over typing and distinguishes errors from results', () => {
  const home = { surface: 'home', typing: true } as const;
  expect(rioActionFor(home)).toBe('listen');
  expect(rioActionFor({ ...home, sending: true })).toBe('think');
  expect(rioActionFor({ ...home, uploading: true })).toBe('read');
  const popup = { surface: 'popup', typing: false } as const;
  expect(rioActionFor(popup)).toBe('wave');
  expect(rioActionFor({ ...popup, typing: true, sending: true })).toBe('read');
  expect(rioActionFor({ ...popup, reply: { role: 'rio', isError: true } })).toBe('idle');
  expect(rioActionFor({ ...popup, reply: { role: 'rio', actionHref: '/acts' } })).toBe('point');
  expect(rioActionFor({ ...popup, reply: { role: 'rio', answerReady: true } })).toBe('found');
});
