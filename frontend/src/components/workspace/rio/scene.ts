import {
  DirectionalLight,
  CanvasTexture,
  HemisphereLight,
  Mesh,
  MeshBasicMaterial,
  type Material,
  type Object3D,
  OrthographicCamera,
  PlaneGeometry,
  Scene,
  WebGLRenderer,
} from 'three';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';
import { createRioMotion, type RioGesture } from './motion';

function createShadow() {
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = 128;
  const context = canvas.getContext('2d')!;
  const gradient = context.createRadialGradient(64, 64, 0, 64, 64, 64);
  gradient.addColorStop(0, 'rgba(61,38,16,0.29)');
  gradient.addColorStop(0.55, 'rgba(61,38,16,0.10)');
  gradient.addColorStop(1, 'rgba(61,38,16,0)');
  context.fillStyle = gradient;
  context.fillRect(0, 0, 128, 128);
  const material = new MeshBasicMaterial({
    map: new CanvasTexture(canvas),
    transparent: true,
    depthWrite: false,
  });
  return new Mesh(new PlaneGeometry(1.42, 0.18), material);
}

// Retain only the validated GLB bytes across home / popup swaps. Geometry,
// materials, morph weights and the WebGL context belong to one mount.
let rioBytes: ArrayBuffer | undefined;

function disposeModel(model: Object3D) {
  const materials = new Set<Material>();
  model.traverse((node) => {
    if (!(node instanceof Mesh)) return;
    node.geometry.dispose();
    for (const material of [node.material].flat()) materials.add(material);
  });
  for (const material of materials) material.dispose();
}

export async function mountRio(
  canvas: HTMLCanvasElement,
  signal: AbortSignal,
  blink = true,
  modelUrl = '/rio.glb',
  onComplete?: (action: RioGesture) => void,
  onFailure?: () => void,
) {
  const local = modelUrl === '/rio.glb';
  let data = local ? rioBytes : undefined;
  if (!data) {
    const response = await fetch(modelUrl, { signal });
    if (!response.ok) throw new Error('Rio model unavailable');
    data = await response.arrayBuffer();
  }
  signal.throwIfAborted();
  const { scene: model } = await new GLTFLoader().parseAsync(data, '');
  let renderer: WebGLRenderer | undefined;
  let resize: ResizeObserver | undefined;
  let shadow: ReturnType<typeof createShadow> | undefined;
  let frame = 0;
  let disposed = false;
  function cleanup() {
    if (disposed) return;
    disposed = true;
    signal.removeEventListener('abort', cleanup);
    cancelAnimationFrame(frame);
    resize?.disconnect();
    shadow?.material.map?.dispose();
    disposeModel(model);
    renderer?.dispose();
    // This canvas belongs to this mount only. Never reuse a lost context.
    if (renderer && !renderer.getContext().isContextLost()) renderer.forceContextLoss();
  }

  try {
    signal.throwIfAborted();
    const motion = createRioMotion(model);
    if (local) rioBytes = data;
    const root = model.getObjectByName('Root')!;
    const floor = createShadow();
    shadow = floor;
    model.add(floor);
    const gl = new WebGLRenderer({
      canvas,
      alpha: true,
      antialias: true,
      powerPreference: 'low-power',
    });
    renderer = gl;
    const scene = new Scene();
    const camera = new OrthographicCamera(-1.13, 1.13, 1.88, -0.38, 0.1, 20);
    camera.position.z = 4;
    const softbox = new DirectionalLight(0xfff6ef, 1.85);
    softbox.position.set(-3, 5, 4);
    const rim = new DirectionalLight(0xfff1dd, 2.2);
    rim.position.set(3, 4, -3);
    scene.add(model, new HemisphereLight(0xfffbf7, 0xecd9ca, 1.65), softbox, rim);

    const coarse = matchMedia('(pointer: coarse)').matches;
    let density = window.devicePixelRatio;
    let constrained = false;
    let slowFrames = 0;
    let fastFrames = 0;
    function resizeCanvas() {
      if (disposed || !running) return;
      density = window.devicePixelRatio;
      const ratio = Math.min(density, constrained ? 1 : coarse ? 1.5 : 2);
      const size = Math.max(
        1,
        Math.min(coarse ? 768 : 1024, Math.round(canvas.clientWidth * ratio)),
      );
      if (canvas.width !== size || canvas.height !== size) gl.setSize(size, size, false);
    }
    function adaptResolution(ms: number) {
      slowFrames = ms > 48 ? slowFrames + 1 : 0;
      fastFrames = ms < 39 ? fastFrames + 1 : 0;
      const next = constrained ? fastFrames < 150 : slowFrames >= 15;
      if (density !== window.devicePixelRatio || constrained !== next) {
        constrained = next;
        resizeCanvas();
      }
    }
    let targetX = 0;
    let targetY = 0;
    let last = 0;
    let deadline = 0;
    let running = false;
    function tick(now: number) {
      if (!running || disposed || signal.aborted) return;
      let completed: RioGesture | undefined;
      if (now >= deadline - 1) {
        const delta = last ? now - last : 1000 / 30;
        last = now;
        deadline = deadline && now - deadline < 1000 / 30 ? deadline + 1000 / 30 : now + 1000 / 30;
        try {
          adaptResolution(delta);
          completed = motion.update(Math.min(0.065, delta / 1000), targetX, targetY, blink);
          floor.position.set(root.position.x, -0.018, -0.45);
          floor.scale.setScalar(root.scale.x - root.position.y * 0.6);
          floor.material.opacity = 1 - root.position.y * 2;
          gl.render(scene, camera);
        } catch (error) {
          cleanup();
          onFailure?.();
          if (!onFailure) throw error;
          return;
        }
      }
      if (running && !disposed) frame = requestAnimationFrame(tick);
      // Consumer callbacks must never be mistaken for a WebGL failure.
      if (completed && !disposed) onComplete?.(completed);
    }
    function setVisible(visible: boolean) {
      if (disposed || running === visible) return;
      running = visible;
      cancelAnimationFrame(frame);
      last = deadline = slowFrames = fastFrames = 0;
      if (running) {
        resizeCanvas();
        frame = requestAnimationFrame(tick);
      }
    }
    resize = new ResizeObserver(resizeCanvas);
    resize.observe(canvas);
    signal.addEventListener('abort', cleanup, { once: true });
    setVisible(true);
    return {
      play: motion.play,
      setVisible,
      setBlink(value: boolean) {
        blink = value;
      },
      lookAt(x: number, y: number) {
        targetX = x;
        targetY = y;
      },
    };
  } catch (error) {
    cleanup();
    throw error;
  }
}
