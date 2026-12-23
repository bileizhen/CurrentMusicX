'use strict';

// CurrentMusicX · Aurora / 曜光配色
// Hex without #, as required by GitHub's label API.
const STATUS_LABELS = Object.freeze({
  '状态：排查中': {color: '9987C5', description: '正在复现问题或排查原因'},
  '状态：进行中': {color: '5998CD', description: '已开始处理，正在实现修复或改进'},
  '状态：阻塞': {color: 'D79B63', description: '等待依赖或前置条件，暂时无法继续处理'},
  '状态：待验证': {color: '65AD9B', description: '修复已就绪，等待复测确认结果'},
});
const COLORS = Object.freeze({
  '风险：低': '3AAE95',
  '风险：中': 'D5A34F',
  '风险：高': 'D86870',
  缺陷: 'D87582',
  修复: 'D87582',
  功能请求: '659ED5',
  新功能: '659ED5',
  优化改进: '8E91D3',
  维护: '8995A9',
  杂项: '8995A9',
  持续集成: '8995A9',
  构建: '8995A9',
  重构: '8995A9',
  测试: '8995A9',
  性能优化: 'AD86D1',
  性能: 'AD86D1',
  依赖更新: '93AB79',
  不兼容: 'CF626C',
  '不兼容变更': 'CF626C',
  '模块：播放': '907DCC',
  '模块：歌词': 'CE87B3',
  '模块：音源与网络': '5EA8B8',
  '模块：界面与外观': 'AB8ACA',
  '模块：下载与缓存': 'BF9674',
  '模块：其他': '8B9CAE',
  '等待补充信息': 'D3A856',
  '需要跟进': 'B0AE73',
  '长期未活动': '8C96A5',
  '机器人跳过': '768292',
  '自动关闭待补充': '929CAB',
  '范围过大': 'D89465',
  '维护公告': '589FC5',
  '新手友好': '69B99D',
  '求协助': '73B6C2',
  '重复': '98A1AD',
  '无效': '969AA6',
  '疑问': '9389D0',
  '不处理': '8D96A3',
  '不予处理': '8D96A3',
  '安全': 'D26873',
  '优先级：高': 'D26873',
  '优先级：中': 'D5A34F',
  '优先级：低': '3AAE95',
  '待平台支持': '77A6C0',
  '忽略发布': '8A93A3'
});
const FALLBACK = Object.freeze(['8194B0','8AA7A8','A196BC','A8A27F','B49BA4','90A1B7']);

/** Deterministic fallback keeps unknown/external labels visually cohesive. */
function labelColor(name) {
  if (typeof name !== 'string' || !name.trim()) throw new Error('Label name must be nonempty');
  const key=name.trim().toLowerCase();
  if (Object.hasOwn(STATUS_LABELS,key)) return STATUS_LABELS[key].color;
  if (Object.hasOwn(COLORS,key)) return COLORS[key];
  if ((key.startsWith('风险：') || key.startsWith('风险:'))) return 'B67E81';
  if ((key.startsWith('模块：') || key.startsWith('模块:'))) return '8C9BBB';
  if ((key.startsWith('优先级：') || key.startsWith('优先级:'))) return 'A78E77';
  let hash=0;
  for (const char of key) hash=(hash*31+char.codePointAt(0))>>>0;
  return FALLBACK[hash%FALLBACK.length];
}
function colorChanges(labels) {
  if (!Array.isArray(labels)) throw new Error('Expected array of GitHub labels');
  return labels.filter(item=>item && typeof item.name==='string' &&
    String(item.color||'').toLowerCase()!==labelColor(item.name).toLowerCase())
    .map(item=>({name:item.name,before:item.color,after:labelColor(item.name)}));
}
module.exports={COLORS,STATUS_LABELS,labelColor,colorChanges};
