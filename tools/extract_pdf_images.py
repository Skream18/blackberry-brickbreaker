import sys
import pymupdf
d=pymupdf.open(sys.argv[1]);o=sys.argv[2]
for i,p in enumerate(d):
    pymupdf.Pixmap(d,p.get_images()[0][0]).save(f"{o}/l{i+1:02d}.png")
    if i+1 in(1,9,12,13): print(i+1,[(g['rect'],g.get('fill'),g.get('color')) for g in p.get_drawings()],p.get_image_rects(p.get_images()[0][0]))
