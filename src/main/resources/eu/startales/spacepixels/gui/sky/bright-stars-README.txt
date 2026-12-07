Bright stars bundled with SpacePixels
=====================================

Derived from the HYG database v4.1 by David Nash (astronexus),
https://github.com/astronexus/HYG-Database (hyg/CURRENT/hygdata_v41.csv),
licensed CC BY-SA 4.0, https://creativecommons.org/licenses/by-sa/4.0/.
These derived files are licensed under CC BY-SA 4.0 as well.

bright-stars.bin.gz (gzip): the 4 bytes "HYG1", the number of stars as a
big-endian int, then per star, brightest first: right ascension and
declination in millionths of a degree (J2000, ints), the visual magnitude in
hundredths (short) and the B-V colour index in thousandths (short, -32768 when
unknown). All 119,625 HYG stars except the Sun; HYG follows Hipparcos, which is
complete to about magnitude 8, with fainter stars only partly included.

bright-star-names.txt: "<index>\t<proper name>" for the stars with one, the
index counting from 0 in the order of bright-stars.bin.gz.

The program that writes them (Python 3):

"""Writes SpacePixels' bundled bright-star resource from HYG v4.1 (CC BY-SA 4.0)."""
import csv, gzip, struct, sys
src, out_dir = sys.argv[1], sys.argv[2]
stars = []
for r in csv.DictReader(open(src, encoding='utf-8')):
    if r['id'] == '0' or not r['mag']:
        continue
    ra = float(r['ra']) * 15.0
    dec = float(r['dec'])
    mag = float(r['mag'])
    ci = float(r['ci']) if r['ci'] else None
    stars.append((mag, ra, dec, ci, r['proper'].strip()))
stars.sort(key=lambda s: (s[0], s[1], s[2]))
with gzip.GzipFile(out_dir + '/bright-stars.bin.gz', 'wb', mtime=0) as f:
    f.write(b'HYG1' + struct.pack('>i', len(stars)))
    for mag, ra, dec, ci, _ in stars:
        f.write(struct.pack('>iihh', round(ra * 1e6), round(dec * 1e6), round(mag * 100),
                            -32768 if ci is None else max(-32767, min(32767, round(ci * 1000)))))
with open(out_dir + '/bright-star-names.txt', 'w', encoding='utf-8', newline='\n') as f:
    for i, s in enumerate(stars):
        if s[4]:
            f.write(f'{i}\t{s[4]}\n')
print(len(stars), sum(1 for s in stars if s[4]))
