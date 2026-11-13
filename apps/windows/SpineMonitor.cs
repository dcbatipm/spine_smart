// Read-only BLE monitor: no pairing, writes, motor commands, or firmware changes.
using System;
using System.Globalization;
using System.Text;
using System.Threading;
using Windows.Foundation;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Storage.Streams;

public static class SpineMonitor {
 static volatile bool stop;
 static readonly Guid ServiceId=new Guid("fa5e0001-3a93-4e9c-a5bc-5350494e4501");
 static readonly Guid StateId=new Guid("fa5e0002-3a93-4e9c-a5bc-5350494e4501");
 static readonly Guid AngleId=new Guid("fa5e0003-3a93-4e9c-a5bc-5350494e4501");
 static T Wait<T>(IAsyncOperation<T> op) {
   var task=System.WindowsRuntimeSystemExtensions.AsTask<T>(op);
   for(int i=0;i<100 && !stop;i++) if(task.Wait(200)) return task.Result;
   if(stop) throw new OperationCanceledException();
   throw new TimeoutException("Время ожидания Bluetooth истекло.");
 }
 static string DecodeState(string s) {
   switch(s) { case "SLOUCH": return "отклонение (SLOUCH)"; case "UPRIGHT": return "ровно (UPRIGHT)"; case "TILT_PENDING": return "наклон, ожидание (TILT_PENDING)"; case "MOVING": return "движение (MOVING)"; case "CALIBRATING": return "калибровка (CALIBRATING)"; case "WAIT_SENSOR": return "нет датчика (WAIT_SENSOR)"; case "NEED_CALIBRATION": return "нужна калибровка (NEED_CALIBRATION)"; default: return s; }
 }
 static byte[] Read(GattCharacteristic c) {
   var r=Wait(c.ReadValueAsync(BluetoothCacheMode.Uncached));
   if(r.Status!=GattCommunicationStatus.Success) throw new InvalidOperationException("Bluetooth: "+r.Status);
   var bytes=new byte[r.Value.Length]; using(var reader=DataReader.FromBuffer(r.Value))reader.ReadBytes(bytes); return bytes;
 }
 public static int Main(string[] args) {
  Console.OutputEncoding=Encoding.UTF8;
  Console.CancelKeyPress+=(s,e)=>{stop=true;e.Cancel=true;};
  int sampleLimit=0; if(args.Length==2 && args[0]=="--samples") int.TryParse(args[1],out sampleLimit);
  Console.WriteLine("SPINE SMART — монитор (только чтение)\nПоказан угол относительно калибровки и состояние.\nОстановка: Ctrl+C.\n");
  int attempts=0;
  while(!stop && attempts<3) {
   attempts++;
   var found=new ManualResetEventSlim(false); ulong address=0; BluetoothAddressType addressType=BluetoothAddressType.Unspecified;
   BluetoothLEDevice dev=null; BluetoothLEAdvertisementWatcher watcher=null;
   try {
    Console.WriteLine("Ищу SpineSmart-C0C4 по Bluetooth...");
    watcher=new BluetoothLEAdvertisementWatcher(); watcher.ScanningMode=BluetoothLEScanningMode.Active;
    var handler=new TypedEventHandler<BluetoothLEAdvertisementWatcher,BluetoothLEAdvertisementReceivedEventArgs>((s,e)=>{
      if(e.Advertisement.LocalName=="SpineSmart-C0C4") {address=e.BluetoothAddress;addressType=e.BluetoothAddressType;try {found.Set();} catch(ObjectDisposedException) {}}
    });
    watcher.GetType().GetMethod("add_Received").Invoke(watcher,new object[]{handler}); watcher.Start();
    for(int i=0;i<100&&!stop&&!found.IsSet;i++) found.Wait(200);
    if(stop) break;
    if(!found.IsSet) throw new TimeoutException("Устройство не найдено за 20 секунд.");
    dev=Wait(BluetoothLEDevice.FromBluetoothAddressAsync(address,addressType));
    if(dev==null || dev.Name!="SpineSmart-C0C4") throw new InvalidOperationException("Не удалось открыть SpineSmart-C0C4.");
    var services=Wait(dev.GetGattServicesAsync(BluetoothCacheMode.Uncached));
    if(services.Status!=GattCommunicationStatus.Success) throw new InvalidOperationException("Сервис: "+services.Status);
    GattCharacteristic angle=null,state=null;
    foreach(var svc in services.Services) if(svc.Uuid==ServiceId) {
      var chars=Wait(svc.GetCharacteristicsAsync(BluetoothCacheMode.Uncached));
      if(chars.Status!=GattCommunicationStatus.Success) throw new InvalidOperationException("Данные: "+chars.Status);
      foreach(var c in chars.Characteristics) {if(c.Uuid==AngleId) angle=c; if(c.Uuid==StateId) state=c;}
    }
    if(angle==null||state==null) throw new InvalidOperationException("Характеристики угла и состояния не найдены.");
    Console.WriteLine("Подключено! Значения обновляются примерно каждую секунду.\n");
    int n=0;
    while(!stop) {
      var ab=Read(angle); var sb=Read(state);
      if(ab.Length!=4) throw new InvalidOperationException("Неожиданная длина данных угла.");
      float deg=BitConverter.ToSingle(ab,0); string text=DecodeState(Encoding.UTF8.GetString(sb));
      string angleText=Single.IsNaN(deg)||Single.IsInfinity(deg)?"нет данных":deg.ToString("F1",CultureInfo.GetCultureInfo("ru-RU"))+"°";
      Console.WriteLine("{0:HH:mm:ss}  Угол: {1,-12}  Состояние: {2}",DateTime.Now,angleText,text);
      n++; if(sampleLimit>0 && n>=sampleLimit)return 0;
      for(int i=0;i<10&&!stop;i++)Thread.Sleep(100);
    }
   } catch(OperationCanceledException){break;}
     catch(Exception ex){if(!stop)Console.WriteLine("Нет связи: "+ex.GetBaseException().Message+". Повтор через 3 секунды.");}
   finally {if(dev!=null)dev.Dispose();if(watcher!=null)watcher.Stop();found.Dispose();}
   for(int i=0;i<30&&!stop;i++)Thread.Sleep(100);
  }
  if(!stop)Console.WriteLine("Не удалось подключиться. Проверьте, включён ли Bluetooth и питание Spine Smart.");
  return stop?0:1;
 }
}
