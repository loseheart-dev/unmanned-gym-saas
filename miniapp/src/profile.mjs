export function profileChanges(profile, rawName, avatar) {
  const nickname = rawName.trim()
  const changes = {}
  if (nickname !== (profile.nickname || '').trim()) {
    if (!nickname || nickname.length > 64 || /[\u0000-\u001f\u007f-\u009f]/.test(nickname)) {
      throw Error('请输入 1 至 64 个字符的昵称')
    }
    changes.nickname = nickname
  }
  if (avatar && avatar !== profile.avatarData) changes.avatarData = avatar
  if (!Object.keys(changes).length) throw Error('请更换头像或填写昵称')
  return changes
}

// Keep the crop in source pixels so dragging, zooming and export use the same rectangle.
export function cropRect({width, height}, zoom = 1, cx = width / 2, cy = height / 2) {
  const size = Math.min(width, height) / Math.max(1, Math.min(3, zoom))
  return {
    x: Math.max(0, Math.min(width - size, cx - size / 2)),
    y: Math.max(0, Math.min(height - size, cy - size / 2)),
    size
  }
}

export function shiftCrop(photo, rect, zoom, dx = 0, dy = 0) {
  return cropRect(photo, zoom, rect.x + rect.size / 2 - dx, rect.y + rect.size / 2 - dy)
}
