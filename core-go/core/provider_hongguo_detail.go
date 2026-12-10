package core

import (
	"bytes"
	"context"
	"crypto/md5"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
)

type hongguoDetailEntry struct {
	Drama     Drama
	Chapters  []Chapter
	ExpiresAt time.Time
}

type hongguoDetailCall struct {
	done  chan struct{}
	entry hongguoDetailEntry
	err   error
}

func (downloader *Downloader) hongguoAppDetail(ctx context.Context, seriesID string) (hongguoDetailEntry, error) {
	if !hongguoNumericID.MatchString(seriesID) {
		return hongguoDetailEntry{}, errors.New("红果剧集 ID 无效")
	}
	client := downloader.hongguoClient()
	client.mu.Lock()
	if cached, found := client.details[seriesID]; found && time.Now().Before(cached.ExpiresAt) {
		client.mu.Unlock()
		return cached, nil
	}
	if pending := client.pending[seriesID]; pending != nil {
		client.mu.Unlock()
		select {
		case <-ctx.Done():
			return hongguoDetailEntry{}, ctx.Err()
		case <-pending.done:
			if (errors.Is(pending.err, context.Canceled) || errors.Is(pending.err, context.DeadlineExceeded)) && ctx.Err() == nil {
				return downloader.hongguoAppDetail(ctx, seriesID)
			}
			return pending.entry, pending.err
		}
	}
	pending := &hongguoDetailCall{done: make(chan struct{})}
	client.pending[seriesID] = pending
	client.mu.Unlock()

	// 优先走真实 551 Argus/Ladon 签名 + 注册身份（修复旧 sign6 被网关拦截返回空体的问题）
	result, err := downloader.hongguoAppDetail551(ctx, seriesID)
	var entry hongguoDetailEntry
	if err == nil {
		entry, err = parseHongguoAppDetail(result, seriesID)
	}
	// 若 551 路径失败，再回退旧 hongguoAppRequest 兜底
	if err != nil && ctx.Err() == nil {
		if legacyResult, legacyErr := downloader.hongguoAppRequest(ctx, http.MethodPost, "/novel/player/video_detail/v1/", nil, map[string]any{"series_id": seriesID}); legacyErr == nil {
			if legacyEntry, parseErr := parseHongguoAppDetail(legacyResult, seriesID); parseErr == nil {
				entry, err = legacyEntry, nil
			}
		}
	}

	client.mu.Lock()
	if err == nil {
		if len(client.details) >= 128 {
			client.details = map[string]hongguoDetailEntry{}
		}
		entry.ExpiresAt = time.Now().Add(5 * time.Minute)
		client.details[seriesID] = entry
	}
	pending.entry, pending.err = entry, err
	delete(client.pending, seriesID)
	close(pending.done)
	client.mu.Unlock()
	return entry, err
}

// hongguoAppDetail551 使用与 video_tab 一致的真实 551 Argus + Ladon 签名请求剧集详情。
func (downloader *Downloader) hongguoAppDetail551(ctx context.Context, seriesID string) (map[string]any, error) {
	hosts := []string{
		"api5-normal-sinfonlineb.fqnovel.com",
		"api5-normal-hl.fqnovel.com",
	}
	body, err := json.Marshal(map[string]any{"series_id": seriesID})
	if err != nil {
		return nil, err
	}
	stub := strings.ToUpper(fmt.Sprintf("%X", md5.Sum(body)))

	var lastErr error
	for _, host := range hosts {
		identity, idErr := downloader.hongguoFreshPlaybackIdentity(ctx)
		if idErr != nil {
			lastErr = idErr
			continue
		}
		khronos := time.Now().Unix()
		ticket := time.Now().UnixMilli()

		var parts []string
		appendPair := func(key, value string) {
			parts = append(parts, hongguoPyEncode(key)+"="+hongguoPyEncode(value))
		}
		for _, key := range []string{
			"aid", "app_name", "version_code", "version_name", "manifest_version_code",
			"update_version_code", "channel", "device_platform", "os", "ssmix",
			"device_type", "device_brand", "language", "os_api", "os_version",
			"resolution", "dpi", "ac", "host_abi", "dragon_device_type",
			"pv_player", "compliance_status", "need_personal_recommend",
			"player_so_load", "is_android_pad_screen",
		} {
			appendPair(key, hongguoVideoTabDevice[key])
		}
		appendPair("device_id", identity.deviceID)
		appendPair("iid", identity.installID)
		if identity.cdid != "" {
			appendPair("cdid", identity.cdid)
		}
		appendPair("ts", strconv.FormatInt(khronos, 10))
		appendPair("_rticket", strconv.FormatInt(ticket, 10))
		query := strings.Join(parts, "&")

		signature, sigErr := hongguoPlaybackSignHeaders(query, body, khronos)
		if sigErr != nil {
			lastErr = sigErr
			continue
		}

		reqURL := "https://" + host + "/novel/player/video_detail/v1/?" + query
		request, reqErr := http.NewRequestWithContext(ctx, http.MethodPost, reqURL, bytes.NewReader(body))
		if reqErr != nil {
			lastErr = reqErr
			continue
		}
		request.Header.Set("User-Agent", hongguoVideoTabUserAgent())
		request.Header.Set("Accept", "application/json; charset=utf-8,application/x-protobuf")
		request.Header.Set("Content-Type", "application/json; charset=utf-8")
		request.Header.Set("sdk-version", "2")
		request.Header.Set("x-xs-from-web", "0")
		request.Header.Set("passport-sdk-version", "50561")
		request.Header.Set("x-ss-dp", "8662")
		for key, value := range signature {
			request.Header.Set(key, value)
		}
		request.Header.Set("x-ss-stub", stub)
		request.Header.Set("x-tt-dt", "")
		request.Header.Set("x-tt-store-region", "cn")
		request.Header.Set("x-tt-store-region-src", "did")
		request.Header.Set("x-tt-request-tag", "t=0;n=0")

		response, doErr := downloader.doPreparedCatalogRequest(request, 15*time.Second, nil)
		if doErr != nil {
			lastErr = doErr
			if ctx.Err() != nil {
				return nil, doErr
			}
			continue
		}
		content, readErr := io.ReadAll(io.LimitReader(response.Body, providerMaxBodyBytes+1))
		response.Body.Close()
		if readErr != nil {
			lastErr = readErr
			continue
		}
		if response.StatusCode != http.StatusOK {
			lastErr = fmt.Errorf("红果详情接口 HTTP %d", response.StatusCode)
			continue
		}
		if len(content) == 0 || len(content) > providerMaxBodyBytes {
			lastErr = errors.New("红果详情接口返回空响应")
			continue
		}
		var parsed map[string]any
		decoder := json.NewDecoder(bytes.NewReader(content))
		decoder.UseNumber()
		if decErr := decoder.Decode(&parsed); decErr != nil || parsed == nil {
			lastErr = errors.New("红果详情接口返回格式异常")
			continue
		}
		if code := firstNonEmpty(mapString(parsed, "code", "Code", "status_code"), mapString(nestedMap(parsed, "BaseResp"), "StatusCode")); code != "" && code != "0" {
			lastErr = fmt.Errorf("红果详情接口暂不可用（%s）", truncate(code, 20))
			continue
		}
		return parsed, nil
	}
	if lastErr == nil {
		lastErr = errors.New("红果详情接口请求失败")
	}
	return nil, lastErr
}

func parseHongguoAppDetail(result map[string]any, seriesID string) (hongguoDetailEntry, error) {
	detail := nestedMap(result, "data", "video_data")
	if len(detail) == 0 {
		detail = nestedMap(result, "data")
	}
	returnedID := mapString(detail, "series_id_str", "series_id")
	if returnedID != "" && returnedID != seriesID {
		return hongguoDetailEntry{}, errors.New("红果 App 未返回所请求的剧集")
	}
	entry := hongguoDetailEntry{Drama: hongguoDramaFromAny(detail, "短剧")}
	seen := map[string]bool{}
	episodes := map[int]bool{}
	var rows []any
	for _, key := range []string{"video_list", "item_list", "episode_list", "episodes", "chapter_list"} {
		if rows = anyList(detail[key]); len(rows) > 0 {
			break
		}
	}
	if len(rows) == 0 {
		if seriesInfo := nestedMap(result, "data", "series_info"); len(seriesInfo) > 0 {
			for _, key := range []string{"video_list", "item_list", "episode_list"} {
				if rows = anyList(seriesInfo[key]); len(rows) > 0 {
					break
				}
			}
		}
	}
	for i, row := range rows {
		video, _ := row.(map[string]any)
		if len(video) == 0 {
			continue
		}
		videoID := mapString(video, "vid", "video_id", "item_id", "episode_id")
		if !hongguoNumericID.MatchString(videoID) {
			continue
		}
		if identifier := mapString(video, "series_id"); identifier != "" && identifier != seriesID {
			continue
		}
		index, err := strconv.Atoi(mapString(video, "vid_index", "episode_index", "index"))
		if err != nil || index < 1 {
			index = i + 1
		}
		if seen[videoID] || episodes[index] {
			continue
		}
		seen[videoID], episodes[index] = true, true
		entry.Chapters = append(entry.Chapters, Chapter{
			ID:             providerChapterID(sourceHongguo, seriesID, videoID),
			Source:         sourceHongguo,
			Title:          fmt.Sprintf("第%d集", index),
			VideoURL:       "hongguo-cenc://" + videoID,
			CurrentEpisode: rawEpisode(index),
		})
	}
	sort.Slice(entry.Chapters, func(left, right int) bool {
		leftIndex, _ := strconv.Atoi(entry.Chapters[left].EpisodeString(left + 1))
		rightIndex, _ := strconv.Atoi(entry.Chapters[right].EpisodeString(right + 1))
		return leftIndex < rightIndex
	})
	if len(entry.Chapters) == 0 {
		return entry, errors.New("红果 App 未返回有效分集列表")
	}
	return entry, nil
}

func (downloader *Downloader) hongguoCachedDrama(drama Drama) Drama {
	source, seriesID, valid := splitProviderDramaID(drama.ID)
	if !valid || source != sourceHongguo {
		return drama
	}
	client := downloader.hongguoClient()
	client.mu.Lock()
	defer client.mu.Unlock()
	if cached, found := client.details[seriesID]; found && time.Now().Before(cached.ExpiresAt) {
		return mergeDramaMetadata(cached.Drama, drama)
	}
	return drama
}
