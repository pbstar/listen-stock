// Java 与本地页面的双向接口，随静态检查使用，不打入页面。
interface Window {
  AndroidPort: {
    ready(): void;
    screen(handleBack: boolean, view: string): void;
    notifications(enabled: boolean): void;
    floating(enabled: boolean): void;
    refresh(): void;
    screenOff(enabled: boolean, confirmed: boolean): void;
    query(id: string, type: 'search' | 'detail' | 'minutes' | 'previous', key: string): void;
    change(id: string, action: 'stocks' | 'monitor' | 'voice' | 'alarm' | 'cancel' | 'read', data: string): void;
  };
  portState(json: string): void;
  portResult(id: string, value: string | null): void;
  portVisibility(visible: boolean): void;
  portMessages(): void;
  portBack(): void;
  portBattery(): void;
  portError(text: string): void;
}
