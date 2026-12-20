package com.osrsevents;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import javax.swing.Icon;
import net.runelite.client.ui.ColorScheme;

/** The refresh button's face: a round arrow, or how the last refresh went. Drawn, so it stays sharp on a scaled screen. */
class RefreshIcon implements Icon
{
	enum Shape
	{
		ARROW,
		DONE,
		FAILED
	}

	private static final int SIZE = 16;

	private final Shape shape;

	RefreshIcon(Shape shape)
	{
		this.shape = shape;
	}

	@Override
	public void paintIcon(Component c, Graphics graphics, int x, int y)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.translate(x, y);
		g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

		Path2D path = new Path2D.Double();
		switch (shape)
		{
			case DONE:
				g.setColor(ColorScheme.PROGRESS_COMPLETE_COLOR);
				path.moveTo(3, 8.5);
				path.lineTo(6.5, 12);
				path.lineTo(13, 4.5);
				g.draw(path);
				break;
			case FAILED:
				g.setColor(ColorScheme.PROGRESS_ERROR_COLOR);
				path.moveTo(4, 4);
				path.lineTo(12, 12);
				path.moveTo(12, 4);
				path.lineTo(4, 12);
				g.draw(path);
				break;
			default:
				g.setColor(c.isEnabled() ? Color.WHITE : ColorScheme.MEDIUM_GRAY_COLOR);
				// Open at the top right, where the arrow head sits.
				g.draw(new Arc2D.Double(2.5, 2.5, 11, 11, 50, 280, Arc2D.OPEN));
				path.moveTo(14, 1.5);
				path.lineTo(14, 6.5);
				path.lineTo(9, 6.5);
				path.closePath();
				g.fill(path);
		}
		g.dispose();
	}

	@Override
	public int getIconWidth()
	{
		return SIZE;
	}

	@Override
	public int getIconHeight()
	{
		return SIZE;
	}
}
