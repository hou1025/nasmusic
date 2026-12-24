// 音效页（V2）：模式三态、12 蝰蛇预设 / 6 车载预设、8 模块开关、10 段 EQ、恢复默认、V4A 裁剪文案。
// 配置层全对齐安卓（FX-01~04/10）；DSP 效果层按 architecture §5.2 默认 Noop 保底。
// 待 DevEco 编译验证（本机无 DevEco SDK，仅静态自查）。

import router from '@ohos.router';
import { SettingsState } from '../model/SettingsState';
import { PresetDef } from '../core/EqCodec';
import { appSettingsStore } from '../state/SettingsStore';
import { playbackCore } from '../playback/PlaybackCore';
import { V4A_NOT_SUPPORTED_TEXT, noopEffectEngine } from '../playback/AudioEffectEngine';
import {
  SoundMode, soundModeLabel, viperPreset, carPreset, effectiveEqDb,
  parseEq, toEqString, VIPER_ALL, viperModuleEnabled,
  VIPER_EQUALIZER, VIPER_DYNAMIC_BASS, VIPER_CLARITY, VIPER_SURROUND,
  VIPER_REVERB, VIPER_PLAYBACK_GAIN, VIPER_LIMITER, VIPER_SPECTRAL_EXTEND,
  EQ_MIN_DB, EQ_MAX_DB
} from '../core/EqCodec';
import { GlobalStateBanner } from '../components/GlobalStateBanner';

const VIPER_KEYS: string[] = [
  'ORIGINAL', 'POP', 'ROCK', 'JAZZ', 'CLASSICAL', 'ELECTRONIC',
  'VOCAL', 'BASS', 'HEADPHONE', 'LIVE', 'ACG', 'HIPHOP'
];
const CAR_KEYS: string[] = ['CITY', 'HIGHWAY', 'NIGHT', 'ALL_SEATS', 'ACG', 'LIVE'];
const MODULE_LABELS: string[] = [
  '均衡器', '动态低音', '清晰度', '环绕', '混响', '播放增益', '限幅器', '频谱扩展'
];
const MODULE_BITS: number[] = [
  VIPER_EQUALIZER, VIPER_DYNAMIC_BASS, VIPER_CLARITY, VIPER_SURROUND,
  VIPER_REVERB, VIPER_PLAYBACK_GAIN, VIPER_LIMITER, VIPER_SPECTRAL_EXTEND
];

@Entry
@ComponentV2
struct SoundEffectPage {
  @Local eqDb: number[] = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];

  aboutToAppear(): void {
    const settings: SettingsState = appSettingsStore.settings;
    this.eqDb = parseEq(settings.soundCustomEq) ?? effectiveEqDb(
      settings.soundMode, settings.viperPreset, settings.carPreset,
      settings.soundCustomEq, settings.viperModules
    );
  }

  private applyConfig(): void {
    playbackCore.setEffectConfig(appSettingsStore.settings.soundMode,
      appSettingsStore.settings.viperModules);
  }

  private async setMode(mode: SoundMode): Promise<void> {
    await appSettingsStore.intentSetString('sound_mode', mode);
    this.applyConfig();
  }

  private async setPreset(key: string): Promise<void> {
    const mode: string = appSettingsStore.settings.soundMode;
    await appSettingsStore.intentSetString(mode === SoundMode.CAR ? 'car_preset' : 'viper_preset', key);
    this.eqDb = effectiveEqDb(
      appSettingsStore.settings.soundMode,
      appSettingsStore.settings.viperPreset,
      appSettingsStore.settings.carPreset,
      appSettingsStore.settings.soundCustomEq,
      appSettingsStore.settings.viperModules
    );
  }

  private async toggleModule(bit: number): Promise<void> {
    const current: number = appSettingsStore.settings.viperModules;
    const next: number = (current ^ bit) & VIPER_ALL;
    await appSettingsStore.intentSetNumber('viper_modules', next);
    this.applyConfig();
  }

  build() {
    Scroll() {
      Column() {
        // XC-03：音效配置恒存在，只挂无网/失败/权限被拒提示条，不清空配置。
        GlobalStateBanner({ cachedCount: 1 })
        Row() {
          Text('音效与均衡器').fontSize(18).fontWeight(FontWeight.Bold).layoutWeight(1)
          Text('返回').fontSize(13).fontColor('#FF0A59F7')
            .onClick(() => { router.back(); })
        }.width('100%')

        Text('工作模式').fontSize(13).fontColor('#FF666666').width('100%').margin({ top: 14 })
        Row() {
          ForEach([SoundMode.OFF, SoundMode.VIPER, SoundMode.CAR], (mode: SoundMode) => {
            Text(soundModeLabel(mode)).fontSize(12)
              .fontColor(appSettingsStore.settings.soundMode === mode ? '#FFFFFFFF' : '#FF555555')
              .padding({ left: 12, right: 12, top: 6, bottom: 6 })
              .backgroundColor(appSettingsStore.settings.soundMode === mode ? '#FF0A59F7' : '#FFF2F2F2')
              .borderRadius(16).margin({ right: 8 })
              .onClick(() => { this.setMode(mode); })
          }, (mode: SoundMode): string => mode)
        }.width('100%').margin({ top: 6 })

        Text(appSettingsStore.settings.soundMode === SoundMode.CAR ? '车载预设' : '蝰蛇预设')
          .fontSize(13).fontColor('#FF666666').width('100%').margin({ top: 14 })
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(appSettingsStore.settings.soundMode === SoundMode.CAR ? CAR_KEYS : VIPER_KEYS,
            (key: string) => {
              const def: PresetDef = appSettingsStore.settings.soundMode === SoundMode.CAR
                ? carPreset(key) : viperPreset(key);
              Text(def.label).fontSize(12)
                .padding({ left: 10, right: 10, top: 6, bottom: 6 })
                .backgroundColor('#FFF2F2F2').borderRadius(14).margin({ right: 6, bottom: 6 })
                .onClick(() => { this.setPreset(key); })
            }, (key: string): string => key)
        }.width('100%').margin({ top: 6 })

        Text('蝰蛇子模块（位掩码）').fontSize(13).fontColor('#FF666666').width('100%').margin({ top: 14 })
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(MODULE_BITS, (bit: number, index: number) => {
            Text(`${viperModuleEnabled(appSettingsStore.settings.viperModules, bit) ? '✓ ' : ''}${MODULE_LABELS[index]}`)
              .fontSize(12).padding({ left: 10, right: 10, top: 6, bottom: 6 })
              .backgroundColor('#FFF2F2F2').borderRadius(14).margin({ right: 6, bottom: 6 })
              .onClick(() => { this.toggleModule(bit); })
          }, (bit: number, index: number): string => `${index}:${bit}`)
        }.width('100%').margin({ top: 6 })

        Text('10 段均衡器（dB）').fontSize(13).fontColor('#FF666666').width('100%').margin({ top: 14 })
        ForEach(this.eqDb, (value: number, index: number) => {
          Row() {
            Text(`${index}`).fontSize(11).width(24)
            Slider({ value: value, min: EQ_MIN_DB, max: EQ_MAX_DB, step: 1 })
              .layoutWeight(1)
              .onChange((next: number, mode: SliderChangeMode): void => {
                if (mode === SliderChangeMode.End) {
                  const copy: number[] = this.eqDb.slice();
                  copy[index] = next;
                  this.eqDb = copy;
                  appSettingsStore.intentSetString('sound_custom_eq', toEqString(copy));
                }
              })
            Text(`${value}`).fontSize(11).width(36).textAlign(TextAlign.End)
          }.width('100%')
        }, (value: number, index: number): string => `${index}`)

        Row({ space: 8 }) {
          Button('恢复默认').layoutWeight(1).onClick(async (): Promise<void> => {
            await appSettingsStore.intentResetSoundEffect();
            this.applyConfig();
            this.eqDb = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
          })
        }.width('100%').margin({ top: 12 })

        Text(V4A_NOT_SUPPORTED_TEXT).fontSize(12).fontColor('#FF999999').width('100%')
          .margin({ top: 12 })
        Text(`当前效果档位：${noopEffectEngine.availability().equalizer ? 'DSP' : 'Noop 保底'}`)
          .fontSize(11).fontColor('#FF999999').width('100%').margin({ top: 4 })
      }.width('100%').padding(16).alignItems(HorizontalAlign.Start)
    }.width('100%').height('100%').backgroundColor('#FFFFFFFF')
  }
}
