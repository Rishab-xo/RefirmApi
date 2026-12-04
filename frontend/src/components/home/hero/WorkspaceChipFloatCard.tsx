import { ChevronDown } from 'lucide-react';
import Image from 'next/image';
import Link from 'next/link';
import { cn } from '@/lib/cn';

export interface WorkspaceChipFloatCardProps {
  label?: string;
  avatarSrc?: string;
  href?: string;
  className?: string;
}

/**
 * Card 3 (Top-Right): Nested frosted workspace pill ("Legal Workspace") paired
 * with a circular advocate portrait photo.
 */
export function WorkspaceChipFloatCard({
  label = 'Legal Workspace',
  avatarSrc = '/images/workspace-avatar.jpg',
  href = '/workspaces',
  className,
}: WorkspaceChipFloatCardProps) {
  return (
    <Link
      href={href}
      className={cn(
        'inline-flex items-center gap-2.5 rounded-full border border-white/65 bg-[#FAF8F5]/55 p-1.5 pr-2 shadow-[0_20px_50px_rgba(120,55,25,0.10)] backdrop-blur-xl transition-transform duration-300 hover:scale-[1.02]',
        className,
      )}
    >
      <span className="inline-flex items-center gap-1.5 rounded-full border border-white/55 bg-white/45 px-3.5 py-1.5 text-xs font-medium text-[#262422]">
        <svg
          viewBox="0 0 16 16"
          fill="currentColor"
          className="h-3.5 w-3.5 text-[#C85B32]"
          aria-hidden="true"
        >
          <path d="M8 1L9.6 6.4L15 8L9.6 9.6L8 15L6.4 9.6L1 8L6.4 6.4L8 1Z" />
        </svg>
        <span>{label}</span>
        <ChevronDown size={13} strokeWidth={1.6} className="text-[#262422]/70" aria-hidden="true" />
      </span>

      <Image
        src={avatarSrc}
        alt="Advocate profile avatar"
        width={32}
        height={32}
        className="h-8 w-8 rounded-full object-cover ring-1 ring-white/80"
      />
    </Link>
  );
}
