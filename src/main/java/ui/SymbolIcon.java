package ui;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;

/** Gezeichnete Symbole: unabhängig von der Schriftart, Farbe folgt der Komponente. */
public final class SymbolIcon implements Icon {

	public enum Type { PLAY, GEAR, CLOSE, EXPAND, ARROW_DOWN, CLASS, INTERFACE, ENUM, RECORD, METHOD }

	private final Type type;
	private final int size;
	private final Color color;

	public SymbolIcon(Type type, int size) { this(type, size, null); }

	public SymbolIcon(Type type, int size, Color color) {
		this.type = type;
		this.size = size;
		this.color = color;
	}

	@Override public int getIconWidth()  { return size; }
	@Override public int getIconHeight() { return size; }

	@Override
	public void paintIcon(Component c, Graphics g, int x, int y) {
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g2.setColor(color != null ? color : c.getForeground());
		g2.translate(x, y);
		g2.scale(size / 16.0, size / 16.0); // alle Formen auf einem 16x16-Raster
		g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

		switch (type) {
			case PLAY       -> g2.fill(polygon(3, 2, 14, 8, 3, 14));
			case ARROW_DOWN -> g2.fill(polygon(3, 5, 13, 5, 8, 11));
			case CLOSE      -> { g2.draw(new Line2D.Double(4, 4, 12, 12)); g2.draw(new Line2D.Double(12, 4, 4, 12)); }
			case EXPAND     -> {
				g2.draw(new Rectangle2D.Double(2, 2, 12, 12));
				g2.draw(new Line2D.Double(8, 5, 8, 11));
				g2.draw(new Line2D.Double(5, 8, 11, 8));
			}
			case GEAR       -> {
				Area gear = new Area(new Ellipse2D.Double(3, 3, 10, 10));
				for (int i = 0; i < 8; i++) {
					Shape tooth = new Rectangle2D.Double(6.5, 0.5, 3, 4);
					gear.add(new Area(AffineTransform.getRotateInstance(i * Math.PI / 4, 8, 8)
							.createTransformedShape(tooth)));
				}
				gear.subtract(new Area(new Ellipse2D.Double(5.5, 5.5, 5, 5)));
				g2.fill(gear);
			}
			case CLASS      -> { g2.draw(polygon(8, 2, 14, 8, 8, 14, 2, 8)); g2.fill(polygon(8, 5, 11, 8, 8, 11, 5, 8)); }
			case INTERFACE  -> g2.draw(polygon(8, 2, 14, 8, 8, 14, 2, 8));
			case ENUM       -> g2.fill(new Ellipse2D.Double(3, 3, 10, 10));
			case RECORD     -> { g2.draw(new Rectangle2D.Double(2.5, 2.5, 11, 11)); g2.fill(new Rectangle2D.Double(5, 5, 6, 6)); }
			case METHOD     -> { g2.draw(new Ellipse2D.Double(2.5, 2.5, 11, 11)); g2.fill(new Ellipse2D.Double(6, 6, 4, 4)); }
		}
		g2.dispose();
	}

	private static Shape polygon(int... p) {
		Polygon polygon = new Polygon();
		for (int i = 0; i < p.length; i += 2) polygon.addPoint(p[i], p[i + 1]);
		return polygon;
	}
}