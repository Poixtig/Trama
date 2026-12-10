package core

import (
	"encoding/binary"
	"errors"
	"io"
)

type mp4Box struct {
	start        int
	payloadStart int
	end          int
	boxType      string
}

func iterMP4Boxes(data []byte, start, end int) []mp4Box {
	if start < 0 {
		start = 0
	}
	if end > len(data) {
		end = len(data)
	}
	var boxes []mp4Box
	pos := start
	for pos+8 <= end {
		size32 := binary.BigEndian.Uint32(data[pos : pos+4])
		boxType := string(data[pos+4 : pos+8])
		header := 8
		boxSize := uint64(size32)
		if size32 == 1 {
			if pos+16 > end {
				break
			}
			boxSize = binary.BigEndian.Uint64(data[pos+8 : pos+16])
			header = 16
		} else if size32 == 0 {
			boxSize = uint64(end - pos)
		}
		if boxSize < uint64(header) || uint64(pos)+boxSize > uint64(end) {
			break
		}
		boxEnd := pos + int(boxSize)
		boxes = append(boxes, mp4Box{
			start:        pos,
			payloadStart: pos + header,
			end:          boxEnd,
			boxType:      boxType,
		})
		pos = boxEnd
	}
	return boxes
}

func setMP4BoxType(data []byte, box mp4Box, newType string) {
	if len(newType) == 4 && box.start+8 <= len(data) {
		copy(data[box.start+4:box.start+8], newType)
	}
}

// decryptCENCMp4 decrypts an ISO BMFF CENC (AES-128-CTR) MP4 buffer in-place.
// It transforms encv/enca -> original format (avc1/hvc1/mp4a), replaces sinf/pssh/senc/saiz/saio
// with "free" boxes of identical size (preserving all file offsets), and decrypts mdat samples.

func parseNonFragSamples(data []byte, stsz, stsc, stco, co64 *mp4Box) []cencSampleRange {
	// Parse stsz
	sp := stsz.payloadStart
	if sp+12 > stsz.end {
		return nil
	}
	defaultSize := binary.BigEndian.Uint32(data[sp+4 : sp+8])
	sampleCount := binary.BigEndian.Uint32(data[sp+8 : sp+12])
	if sampleCount == 0 {
		return nil
	}
	sizes := make([]uint32, sampleCount)
	if defaultSize != 0 {
		for i := range sizes {
			sizes[i] = defaultSize
		}
	} else {
		sc := sp + 12
		for i := uint32(0); i < sampleCount; i++ {
			if sc+4 > stsz.end {
				return nil
			}
			sizes[i] = binary.BigEndian.Uint32(data[sc : sc+4])
			sc += 4
		}
	}

	// Parse chunk offsets (stco or co64)
	var chunkOffsets []uint64
	if stco != nil && stco.payloadStart+8 <= stco.end {
		cnt := binary.BigEndian.Uint32(data[stco.payloadStart+4 : stco.payloadStart+8])
		c := stco.payloadStart + 8
		for i := uint32(0); i < cnt && c+4 <= stco.end; i++ {
			chunkOffsets = append(chunkOffsets, uint64(binary.BigEndian.Uint32(data[c:c+4])))
			c += 4
		}
	} else if co64 != nil && co64.payloadStart+8 <= co64.end {
		cnt := binary.BigEndian.Uint32(data[co64.payloadStart+4 : co64.payloadStart+8])
		c := co64.payloadStart + 8
		for i := uint32(0); i < cnt && c+8 <= co64.end; i++ {
			chunkOffsets = append(chunkOffsets, binary.BigEndian.Uint64(data[c:c+8]))
			c += 8
		}
	}
	if len(chunkOffsets) == 0 {
		return nil
	}

	// Parse stsc
	if stsc.payloadStart+8 > stsc.end {
		return nil
	}
	stscCount := binary.BigEndian.Uint32(data[stsc.payloadStart+4 : stsc.payloadStart+8])
	type stscRow struct {
		firstChunk      uint32
		samplesPerChunk uint32
	}
	rows := make([]stscRow, 0, stscCount)
	rc := stsc.payloadStart + 8
	for i := uint32(0); i < stscCount && rc+12 <= stsc.end; i++ {
		rows = append(rows, stscRow{
			firstChunk:      binary.BigEndian.Uint32(data[rc : rc+4]),
			samplesPerChunk: binary.BigEndian.Uint32(data[rc+4 : rc+8]),
		})
		rc += 12
	}
	if len(rows) == 0 {
		return nil
	}

	samples := make([]cencSampleRange, 0, len(sizes))
	sampleIdx := 0
	rowIdx := 0
	for chunkIdx := uint32(1); chunkIdx <= uint32(len(chunkOffsets)) && sampleIdx < len(sizes); chunkIdx++ {
		for rowIdx+1 < len(rows) && rows[rowIdx+1].firstChunk <= chunkIdx {
			rowIdx++
		}
		offset := chunkOffsets[chunkIdx-1]
		perChunk := rows[rowIdx].samplesPerChunk
		for k := uint32(0); k < perChunk && sampleIdx < len(sizes); k++ {
			sz := sizes[sampleIdx]
			samples = append(samples, cencSampleRange{offset: offset, size: sz})
			offset += uint64(sz)
			sampleIdx++
		}
	}
	return samples
}


func readMP4BoxHeader(r io.Reader) (string, []byte, uint64, bool, error) {
	var hdr [8]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return "", nil, 0, false, err
	}
	size32 := binary.BigEndian.Uint32(hdr[0:4])
	boxType := string(hdr[4:8])
	if size32 == 0 {
		return boxType, append([]byte(nil), hdr[:]...), 0, true, nil
	}
	if size32 == 1 {
		var ext [8]byte
		if _, err := io.ReadFull(r, ext[:]); err != nil {
			return "", nil, 0, false, err
		}
		boxSize := binary.BigEndian.Uint64(ext[:])
		if boxSize < 16 || boxSize > 256<<20 {
			return "", nil, 0, false, errors.New("invalid MP4 box size")
		}
		fullHdr := make([]byte, 16)
		copy(fullHdr[:8], hdr[:])
		copy(fullHdr[8:], ext[:])
		return boxType, fullHdr, boxSize - 16, false, nil
	}
	if size32 < 8 {
		return "", nil, 0, false, errors.New("invalid MP4 box size")
	}
	return boxType, append([]byte(nil), hdr[:]...), uint64(size32 - 8), false, nil
}

// prepareNonFragMoovForStreaming unprotects a non-fragmented moov in-place and extracts
// all encrypted sample schedules if their CENC auxiliary data lives inside moov.

func readMP4Box(r io.Reader) (string, []byte, int, error) {
	var hdr [8]byte
	if _, err := io.ReadFull(r, hdr[:]); err != nil {
		return "", nil, 0, err
	}
	size32 := binary.BigEndian.Uint32(hdr[0:4])
	boxType := string(hdr[4:8])
	if size32 == 0 {
		rest, err := io.ReadAll(io.LimitReader(r, 256<<20))
		if err != nil {
			return "", nil, 0, err
		}
		raw := make([]byte, 8+len(rest))
		copy(raw[:8], hdr[:])
		copy(raw[8:], rest)
		return boxType, raw, 8, nil
	}
	var boxSize uint64
	var fullHdr []byte
	hdrLen := 8
	if size32 == 1 {
		var ext [8]byte
		if _, err := io.ReadFull(r, ext[:]); err != nil {
			return "", nil, 0, err
		}
		boxSize = binary.BigEndian.Uint64(ext[:])
		hdrLen = 16
		fullHdr = make([]byte, 16)
		copy(fullHdr[:8], hdr[:])
		copy(fullHdr[8:], ext[:])
	} else {
		boxSize = uint64(size32)
		fullHdr = hdr[:]
	}
	if boxSize < uint64(hdrLen) || boxSize > 256<<20 {
		return "", nil, 0, errors.New("invalid MP4 box size")
	}
	raw := make([]byte, int(boxSize))
	copy(raw[:hdrLen], fullHdr)
	if int(boxSize) > hdrLen {
		if _, err := io.ReadFull(r, raw[hdrLen:]); err != nil {
			return "", nil, 0, err
		}
	}
	return boxType, raw, hdrLen, nil
}

func moovHasMvex(moov []byte, hdrLen int) bool {
	for _, child := range iterMP4Boxes(moov, hdrLen, len(moov)) {
		if child.boxType == "mvex" {
			return true
		}
	}
	return false
}

// streamDecryptCENCMp4 decrypts both fragmented (moov+mvex+moof/mdat) and non-fragmented faststart
// (ftyp+moov+mdat) ISO BMFF CENC (AES-128-CTR) streams on the fly, invoking onChunk immediately after
// moov and every ~128KB of decrypted media so playback starts in milliseconds.
// Falls back to full-buffer decryptCENCMp4 only when mdat precedes moov or aux info lives outside moov.
