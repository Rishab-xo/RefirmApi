import { MathUtils, Mesh, type Object3D } from 'three';
import { createBird, createBook } from './props';

export type RioAction =
  | 'idle'
  | 'wave'
  | 'listen'
  | 'think'
  | 'read'
  | 'found'
  | 'talk'
  | 'walk'
  | 'jump'
  | 'sleep'
  | 'point';

const { sin, cos, PI } = Math;
const { damp, clamp, smoothstep } = MathUtils;

// All other actions hold or loop until the application changes state.
const gestures = {
  wave: { fadeAt: 1.3, end: 1.65 },
  jump: { fadeAt: 0.7, end: 0.92 },
  talk: { fadeAt: 2.2, end: 2.6 },
};
export type RioGesture = keyof typeof gestures;

export function isGesture(action: RioAction): action is RioGesture {
  return Object.hasOwn(gestures, action);
}

// The GLB uses the character's left and right, with +Z facing the viewer.
export function createRioMotion(model: Object3D) {
  function part(name: string) {
    const node = model.getObjectByName(name);
    if (!node) throw new Error('Missing Rio control: ' + name);
    return node;
  }
  const root = part('Root');
  const body = part('Body');
  const right = part('Arm_R');
  const left = part('Arm_L');
  const feet = [part('Foot_R'), part('Foot_L')];
  const eyes = [part('Eye_R'), part('Eye_L')];
  const mouth = part('Mouth');
  const book = createBook();
  const { bird, wings } = createBird();
  body.add(book);
  root.add(bird);
  const rest = new Map(
    [body, left, right, ...feet, ...eyes].map((node) => [node, node.position.clone()]),
  );
  function move(node: Object3D, x: number, y: number, z: number) {
    const initial = rest.get(node)!;
    node.position.set(initial.x + x, initial.y + y, initial.z + z);
  }
  function shape(node: Object3D, name: string, value: number) {
    if (!(node instanceof Mesh)) return;
    const index = node.morphTargetDictionary?.[name];
    if (index !== undefined && node.morphTargetInfluences)
      node.morphTargetInfluences[index] = value;
  }
  // Blend from the current pose, including when a request interrupts another action.
  const weights: Record<Exclude<RioAction, 'idle'>, number> = {
    wave: 0,
    listen: 0,
    think: 0,
    read: 0,
    found: 0,
    talk: 0,
    walk: 0,
    jump: 0,
    sleep: 0,
    point: 0,
  };
  const actions = Object.keys(weights) as Array<keyof typeof weights>;
  let action: RioAction = 'idle';
  let elapsed = 0;
  let clock = 0;
  let gazeX = 0;
  let gazeY = 0;
  let jumpTime = 1;
  let walkTime = 0;
  let waveTime = 0;
  let foundTime = 0;
  let previousLeap = 0;
  let leap = 0;
  function play(next: RioAction) {
    if (next === 'jump') {
      previousLeap = leap;
      jumpTime = 0;
    }
    // Keep the outgoing gesture's phase during its blend out.
    if (next === 'wave' && weights.wave < 0.01) waveTime = 0;
    if (next === 'walk' && weights.walk < 0.01) walkTime = 0;
    if (next === 'found') foundTime = 0;
    action = next;
    elapsed = 0;
  }
  function update(dt: number, x: number, y: number, blink: boolean): RioGesture | undefined {
    clock += dt;
    elapsed += dt;
    jumpTime += dt;
    walkTime += dt;
    waveTime += dt;
    foundTime += dt;
    const gesture = isGesture(action) ? gestures[action] : undefined;
    const fade = gesture ? 1 - smoothstep(elapsed, gesture.fadeAt, gesture.end) : 1;
    for (const key of actions) weights[key] = damp(weights[key], action === key ? fade : 0, 13, dt);
    const { wave, listen, think, read, found, talk, walk, jump, sleep, point } = weights;
    const step = sin(clock * 9);
    const stride = walk * step;
    const breath = sin(clock * 2.15);
    leap =
      previousLeap * (1 - smoothstep(jumpTime, 0, 0.14)) +
      jump * sin(PI * clamp((jumpTime - 0.16) / 0.51, 0, 1));
    const compress = (at: number) => Math.exp(-(((jumpTime - at) / 0.075) ** 2));
    const crouch = jump * (compress(0.12) + compress(0.71));
    const lift = 0.205 * leap + 0.05 * Math.abs(stride);
    const flutter = sin(clock * 13);
    const engaged = 1 - read - found - think - sleep;
    gazeX = damp(gazeX, clamp(x, -1, 1) * engaged, 9, dt);
    gazeY = damp(gazeY, clamp(y, -1, 1) * engaged, 9, dt);
    const travel = sin(walkTime * 1.65);
    root.scale.setScalar(1 - 0.34 * walk - 0.06 * found);
    root.position.set(-0.136 * found + 0.47 * travel * walk, lift + 0.03 * found, 0);
    root.rotation.y = 0.72 * walk * Math.tanh(5 * cos(walkTime * 1.65));
    move(body, 0, 0.01 * breath - 0.045 * crouch - 0.044 * sleep + 0.025 * listen, 0);
    body.rotation.set(
      0.13 * read + 0.27 * sleep - 0.13 * think - 0.12 * gazeY + 0.039 * talk * sin(clock * 8),
      0.23 * gazeX + 0.17 * found - 0.126 * think + 0.08 * stride,
      0.025 * breath -
        0.12 * wave +
        0.16 * listen -
        0.14 * think +
        0.105 * found -
        0.085 * stride +
        0.12 * leap,
    );
    body.scale.set(1 + 0.035 * crouch, 1 - 0.055 * crouch + 0.025 * leap, 1);
    feet.forEach((foot, index) => {
      const side = index === 0 ? -1 : 1;
      const swing = side * stride;
      move(
        foot,
        0.047 * leap * side,
        0.079 * Math.max(0, swing) - 0.055 * leap,
        0.14 * swing + 0.055 * read,
      );
      foot.rotation.set(-0.42 * swing, 0, side * (0.38 * leap + 0.12 * read));
    });

    // Right mitten rotates up from a relaxed pose. Both mittens meet the book covers.
    const raised = Math.min(1, wave + leap);
    move(
      right,
      -0.012 + 0.022 * raised + 0.387 * read + 0.347 * think + 0.11 * found,
      0.105 - 0.085 * raised - 0.33 * read - 0.21 * think - 0.23 * found,
      -0.09 + 0.09 * raised + 0.48 * read + 0.3 * think + 0.31 * found,
    );
    right.rotation.set(
      0.52 * stride + 0.55 * think,
      0,
      2.28 * (1 - raised - read - think - found) +
        wave * (0.25 + 0.41 * sin(waveTime * 14)) +
        0.65 * leap -
        0.73 * read -
        0.58 * think -
        0.31 * found,
    );
    move(
      left,
      -0.25 * read - 0.02 * point,
      -0.19 * read + 0.05 * found,
      0.6 * read + 0.26 * found + 0.14 * point,
    );
    left.rotation.set(
      -0.52 * stride - 0.42 * read,
      0,
      2.53 * leap + 1.44 * found + 1.31 * point - 0.82 * read + 0.052 * breath,
    );
    book.visible = read > 0.01;
    book.scale.setScalar(read);
    book.position.set(0, -0.52 + 0.05 * read, 0.55);
    book.rotation.x = 0.25;
    bird.visible = found > 0.01;
    bird.position.set(1.055, 1.01 + 0.26 * (1 - found) + 0.028 * breath, 0.42);
    bird.scale.setScalar(found);
    wings.forEach((wing, i) => {
      wing.rotation.x =
        (i === 0 ? -1 : 1) * (0.1 + 0.54 * flutter * (1 - smoothstep(foundTime, 0.45, 1.3)));
    });

    const shut = blink ? Math.max(0, 1 - Math.abs((clock % 4.65) - 3.91) / 0.115) : 0;
    const happy = clamp(wave + leap + found, 0, 1);
    const closed = sleep + (1 - sleep) * shut;
    const open = (1 - closed) * (1 - happy);
    const scan = read * (0.5 - ((clock * 0.78) % 1));
    for (const eye of eyes) {
      move(
        eye,
        0.036 * gazeX + 0.043 * found - 0.036 * think - 0.12 * scan,
        0.025 * gazeY - 0.055 * read + 0.036 * think + 0.021 * found,
        0.006,
      );
      shape(eye, 'Open', open * (1 - think));
      shape(eye, 'Focus', open * think);
      shape(eye, 'Blink', closed);
    }
    shape(mouth, 'Neutral', 0.55 * read + 0.7 * sleep);
    shape(mouth, 'Ponder', think * 0.82);
    shape(mouth, 'Talk', talk * (0.51 + 0.36 * sin(15 * clock) + 0.11 * cos(22 * clock)));
    if (isGesture(action) && elapsed >= gestures[action].end) {
      const completed = action;
      action = 'idle';
      return completed;
    }
  }
  return { play, update };
}
