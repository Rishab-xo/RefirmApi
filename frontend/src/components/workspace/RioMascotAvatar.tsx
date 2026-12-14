'use client';

import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from 'react';
import { cn } from '@/lib/cn';
import { observeRio } from './rio/visibility';
import type { RioAction, RioGesture } from './rio/motion';
import type { mountRio } from './rio/scene';

interface RioMascotAvatarProps {
  /** Supply a pose to opt into 3D. Small transcript icons use the static sprite. */
  action?: RioAction;
  /** Change this value to replay the same gesture. */
  actionKey?: string | number;
  /** Fires once for a finished wave, jump or talk. Interrupted gestures are cancelled. */
  onActionComplete?: (action: RioGesture) => void;
  alt?: string;
  decorative?: boolean;
  blink?: boolean;
  happyOnHover?: boolean;
  className?: string;
  imageClassName?: string;
}

type RioController = Awaited<ReturnType<typeof mountRio>>;

function RioCanvas({
  action = 'idle',
  actionKey,
  blink = true,
  happyOnHover,
  onActionComplete,
}: RioMascotAvatarProps) {
  const host = useRef<HTMLSpanElement>(null);
  const rig = useRef<RioController | undefined>(undefined);
  const [greet, setGreet] = useState(false);
  const pose = greet && happyOnHover && action === 'idle' ? 'wave' : action;
  const completed = useRef(false);
  const onComplete = useEffectEvent((gesture: RioGesture) => {
    completed.current = true;
    onActionComplete?.(gesture);
  });
  const initialize = useEffectEvent((controller: RioController) => {
    controller.setBlink(blink);
    controller.play(completed.current ? 'idle' : pose);
  });
  useLayoutEffect(() => {
    completed.current = false;
    rig.current?.play(pose);
  }, [pose, actionKey]);
  useEffect(() => {
    rig.current?.setBlink(blink);
  }, [blink]);

  useEffect(() => {
    const element = host.current!;
    if (!window.WebGL2RenderingContext || !window.IntersectionObserver || !window.ResizeObserver)
      return;
    let pending: AbortController | undefined;
    let timer: number | undefined;
    let active = false;
    let failures = 0;
    function stop() {
      window.clearTimeout(timer);
      pending?.abort();
      pending = undefined;
      rig.current = undefined;
      element.replaceChildren();
    }
    async function start() {
      if (!active || pending) return;
      pending = new AbortController();
      const { signal } = pending;
      function failed() {
        if (signal.aborted) return;
        stop();
        if (active && failures < 2) {
          failures++;
          timer = window.setTimeout(start, failures * 600);
        }
      }
      timer = window.setTimeout(failed, 15000);
      try {
        const { mountRio } = await import('./rio/scene');
        if (signal.aborted) return;
        const canvas = document.createElement('canvas');
        canvas.className = 'block h-full w-full invisible';
        canvas.addEventListener(
          'webglcontextlost',
          (event) => {
            event.preventDefault();
            failed();
          },
          { signal },
        );
        element.append(canvas);
        const controller = await mountRio(canvas, signal, true, '/rio.glb', onComplete, failed);
        if (signal.aborted) return;
        window.clearTimeout(timer);
        rig.current = controller;
        initialize(controller);
        controller.setVisible(active);
        canvas.classList.replace('invisible', 'visible');
        // A repeatedly lost context should not trigger unbounded immediate retries.
        timer = window.setTimeout(() => {
          failures = 0;
        }, 10000);
      } catch {
        failed();
      }
    }
    const disconnect = observeRio(element, (state) => {
      active = state === 'active';
      if (state === 'fallback' || (!active && !rig.current)) stop();
      else if (rig.current) rig.current.setVisible(active);
      else void start();
    });
    function online() {
      if (!active || pending) return;
      window.clearTimeout(timer);
      failures = 0;
      void start();
    }
    window.addEventListener('online', online);
    return () => {
      active = false;
      window.removeEventListener('online', online);
      stop();
      disconnect();
    };
  }, []);
  useEffect(() => {
    const button = host.current?.closest('button');
    if (!happyOnHover || !button) return;
    function focus() {
      setGreet(true);
    }
    function blur() {
      setGreet(false);
    }
    button.addEventListener('focus', focus);
    button.addEventListener('blur', blur);
    return () => {
      button.removeEventListener('focus', focus);
      button.removeEventListener('blur', blur);
    };
  }, [happyOnHover]);
  return (
    <span
      ref={host}
      aria-hidden="true"
      className="absolute inset-0 block h-full w-full"
      onPointerEnter={() => setGreet(true)}
      onPointerMove={(event) => {
        const bounds = event.currentTarget.getBoundingClientRect();
        if (!bounds.width || !bounds.height) return;
        rig.current?.lookAt(
          (2 * (event.clientX - bounds.left)) / bounds.width - 1,
          1 - (2 * (event.clientY - bounds.top)) / bounds.height,
        );
      }}
      onPointerLeave={() => {
        setGreet(false);
        rig.current?.lookAt(0, 0);
      }}
    />
  );
}

export function RioMascotAvatar({
  action,
  actionKey,
  onActionComplete,
  alt = 'Rio',
  decorative = false,
  blink = true,
  happyOnHover = false,
  className,
  imageClassName,
}: RioMascotAvatarProps) {
  return (
    <span
      className={cn('inline-block shrink-0 select-none', className)}
      role={decorative ? undefined : 'img'}
      aria-label={decorative ? undefined : alt}
      aria-hidden={decorative || undefined}
    >
      <span className="relative block h-full w-full has-[canvas.visible]:[&>img]:invisible">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src="/rio-avatar.png"
          alt={decorative ? '' : alt}
          aria-hidden={decorative || undefined}
          className={cn('block h-full w-full object-contain', imageClassName)}
        />
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src="/rio-avatar-blink.png"
          alt=""
          aria-hidden="true"
          className={cn(
            'pointer-events-none absolute inset-0 block h-full w-full object-contain opacity-0',
            blink && 'rio-blink-overlay',
            happyOnHover && 'rio-blink-happy',
            imageClassName,
          )}
        />
        {action && (
          <RioCanvas
            action={action}
            actionKey={actionKey}
            onActionComplete={onActionComplete}
            blink={blink}
            happyOnHover={happyOnHover}
          />
        )}
      </span>
    </span>
  );
}
