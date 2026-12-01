import type { CSSProperties, MouseEventHandler } from 'react';
import type { LucideIcon } from 'lucide-react';

type GlyphProps = { className?: string; style?: CSSProperties; onClick?: MouseEventHandler<SVGSVGElement> };

/**
 * Lucide draws at a fixed 24px and ignores the font size the other icon sets
 * scale by, so its glyphs came out larger than their neighbours. Sized by 1em
 * like the rest; the view box drops most of lucide's 2px margin, which the Ant
 * glyphs beside it don't have, and the stroke stays close to theirs.
 */
export const sizedLucide = (Glyph: LucideIcon) => {
	const SizedGlyph = ({ className, style, onClick }: GlyphProps) =>
		<Glyph className={className} style={style} onClick={onClick} width='1em' height='1em' viewBox='1.5 1.5 21 21'
			strokeWidth={1.75} />;
	SizedGlyph.displayName = `Sized${Glyph.displayName ?? 'Lucide'}`;
	return SizedGlyph;
};
