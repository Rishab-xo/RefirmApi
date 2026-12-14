import {
  BoxGeometry,
  DoubleSide,
  Group,
  Mesh,
  MeshStandardMaterial,
  BufferGeometry,
  Float32BufferAttribute,
} from 'three';

export function createBook() {
  const book = new Group();
  const cover = new MeshStandardMaterial({ color: 0x383333 });
  const paper = new MeshStandardMaterial({ color: 0xfff2d7 });
  const ribbon = new MeshStandardMaterial({ color: 0xffb92f });
  const spine = new Mesh(new BoxGeometry(0.056, 0.34, 0.07), cover);
  spine.position.z = 0.005;
  book.add(spine);
  for (const side of [-1, 1]) {
    const half = new Group();
    half.rotation.z = side * 0.14;
    half.rotation.y = side * 0.28;
    const board = new Mesh(new BoxGeometry(0.4, 0.32, 0.035), cover);
    board.position.set(side * 0.19, 0, 0.024);
    const pages = new Mesh(new BoxGeometry(0.37, 0.31, 0.07), paper);
    pages.position.set(side * 0.185, 0.02, -0.025);
    half.add(pages, board);
    if (side === 1) {
      const tab = new Mesh(new BoxGeometry(0.09, 0.16, 0.016), ribbon);
      tab.position.set(0.27, 0.16, 0.05);
      half.add(tab);
    }
    book.add(half);
  }
  return book;
}

// Each triangle is a fold. Both wings pivot along the back of the paper bird.
export function createBird() {
  const bird = new Group();
  const gold = new MeshStandardMaterial({ color: 0xffae22, side: DoubleSide });
  const light = new MeshStandardMaterial({ color: 0xffd055, side: DoubleSide });
  function fold(parent: Group, coords: number[], material: MeshStandardMaterial) {
    const geometry = new BufferGeometry();
    geometry.setAttribute('position', new Float32BufferAttribute(coords, 3));
    geometry.computeVertexNormals();
    parent.add(new Mesh(geometry, material));
  }
  fold(bird, [-0.23, 0.06, 0, -0.09, 0.13, 0, -0.07, 0.01, 0.03], light);
  const eye = new Mesh(
    new BoxGeometry(0.024, 0.024, 0.012),
    new MeshStandardMaterial({ color: 0x382b1d }),
  );
  eye.position.set(-0.132, 0.072, 0.021);
  bird.add(eye);
  fold(bird, [-0.09, 0.13, 0, -0.04, -0.09, 0, 0.1, -0.03, 0], gold);
  fold(bird, [-0.07, 0.01, 0.03, -0.09, 0.13, 0, -0.04, -0.09, 0], light);
  fold(bird, [-0.04, -0.09, 0, 0.21, 0.07, 0, 0.1, -0.03, 0], light);
  const wings = [-1, 1].map((side) => {
    const wing = new Group();
    wing.rotation.z = side === 1 ? 0 : 0.54;
    fold(wing, [-0.09, 0, 0, 0.1, 0, 0, 0.15, 0.24, side * 0.13], side === 1 ? light : gold);
    bird.add(wing);
    return wing;
  });
  return { bird, wings };
}
