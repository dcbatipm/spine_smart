using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.IO.Ports;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace SpineSmart.UsbMonitor {
    sealed class Sample {
        public readonly double Time;
        public readonly double[] Accel, Gyro;
        public readonly bool Still;

        public Sample(double time, double[] accel, double[] gyro, bool still) {
            Time = time; Accel = accel; Gyro = gyro; Still = still;
        }
    }

    sealed class UsbReader : IDisposable {
        public readonly ConcurrentQueue<Sample> Samples = new ConcurrentQueue<Sample>();
        public volatile string Notice = "Открываю порт…";
        public volatile bool HasData;
        public readonly Task Completion;
        readonly CancellationTokenSource cancel = new CancellationTokenSource();

        public UsbReader(string port, Stopwatch clock) {
            CancellationToken token = cancel.Token;
            Completion = Task.Run(() => ReadPort(port, clock, token));
        }

        public void Stop() { cancel.Cancel(); }

        public void Dispose() {
            Stop();
            var source = cancel;
            Completion.ContinueWith(_ => source.Dispose(), TaskScheduler.Default);
        }

        void ReadPort(string name, Stopwatch clock, CancellationToken token) {
            try {
                using (var port = new SerialPort(name, 115200, Parity.None, 8, StopBits.One) {
                    DtrEnable = false, RtsEnable = false, ReadTimeout = 190, WriteTimeout = 600, NewLine = "\n"
                }) {
                    port.Open();
                    Notice = "Жду показания ESP…";
                    if (token.WaitHandle.WaitOne(650)) return;
                    port.DiscardInBuffer();
                    var json = new JavaScriptSerializer();
                    while (!token.IsCancellationRequested) {
                        double start = clock.Elapsed.TotalSeconds;
                        port.WriteLine("diag");
                        bool found = false;
                        while (clock.Elapsed.TotalSeconds - start < 0.22 && !token.IsCancellationRequested) {
                            string line;
                            try { line = port.ReadLine().Trim(); }
                            catch (TimeoutException) { break; }
                            if (line == "ERR SENSOR_NOT_CONNECTED") {
                                HasData = false; Notice = "ESP отвечает · датчик не найден"; found = true; break;
                            }
                            Sample sample = Parse(json, line, clock.Elapsed.TotalSeconds);
                            if (sample == null) continue;
                            Samples.Enqueue(sample);
                            Sample discarded;
                            while (Samples.Count > 250) Samples.TryDequeue(out discarded);
                            HasData = true; Notice = "Данные поступают"; found = true; break;
                        }
                        if (!found) { HasData = false; Notice = "Жду ответ ESP на команду diag…"; }
                        int rest = (int)Math.Max(0, 100 - (clock.Elapsed.TotalSeconds - start) * 1000);
                        if (token.WaitHandle.WaitOne(rest)) break;
                    }
                }
                Notice = "Отключено";
            } catch (UnauthorizedAccessException) {
                Notice = "Порт занят. Закрой Arduino Serial Monitor или другое окно с этим COM-портом.";
            } catch (Exception e) {
                Notice = token.IsCancellationRequested ? "Отключено" : "Связь потеряна · " + e.Message;
            } finally { HasData = false; }
        }

        static Sample Parse(JavaScriptSerializer json, string line, double time) {
            if (!line.StartsWith("{", StringComparison.Ordinal) || line.IndexOf("\"accel_g\"", StringComparison.Ordinal) < 0) return null;
            try {
                var data = json.Deserialize<Dictionary<string, object>>(line);
                var accel = Numbers(data["accel_g"]);
                var gyro = Numbers(data["gyro_dps"]);
                return accel == null || gyro == null ? null : new Sample(time, accel, gyro, (bool)data["still"]);
            } catch (ArgumentException) { return null; }
              catch (InvalidOperationException) { return null; }
              catch (KeyNotFoundException) { return null; }
              catch (InvalidCastException) { return null; }
              catch (FormatException) { return null; }
              catch (OverflowException) { return null; }
        }

        static double[] Numbers(object value) {
            var values = value as System.Collections.IList;
            if (values == null || values.Count != 3) return null;
            var result = new double[3];
            for (int i = 0; i < 3; ++i) {
                if (values[i] == null || values[i] is bool || values[i] is string) return null;
                double number = Convert.ToDouble(values[i], CultureInfo.InvariantCulture);
                if (double.IsNaN(number) || double.IsInfinity(number)) return null;
                result[i] = number;
            }
            return result;
        }
    }

    sealed class SensorChart : Control {
        readonly string title, unit;
        readonly bool gyro;
        readonly Color[] axes = { Color.FromArgb(29, 95, 200), Color.FromArgb(0, 127, 102), Color.FromArgb(172, 48, 123) };
        readonly Font titleFont = new Font("Segoe UI", 14, FontStyle.Bold);
        readonly Font valueFont = new Font("Segoe UI", 12, FontStyle.Bold);
        readonly Font smallFont = new Font("Segoe UI", 9);
        public List<Sample> Data;
        public double Now;
        public bool Live;

        public SensorChart(string title, string unit, bool gyro) {
            this.title = title; this.unit = unit; this.gyro = gyro;
            BackColor = Color.White;
            DoubleBuffered = true;
            ResizeRedraw = true;
            Dock = DockStyle.Fill;
        }

        double[] Values(Sample sample) { return gyro ? sample.Gyro : sample.Accel; }

        protected override void OnPaint(PaintEventArgs args) {
            base.OnPaint(args);
            var g = args.Graphics;
            g.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            Rectangle r = ClientRectangle;
            if (r.Width < 260 || r.Height < 150) return;
            using (var ink = new SolidBrush(Color.FromArgb(22, 38, 59)))
            using (var muted = new SolidBrush(Color.FromArgb(83, 103, 124)))
            using (var frame = new Pen(Color.FromArgb(220, 228, 237)))
            using (var grid = new Pen(Color.FromArgb(232, 237, 243)))
            using (var zero = new Pen(Color.FromArgb(197, 209, 221))) {
                g.DrawRectangle(frame, 0, 0, r.Width - 1, r.Height - 1);
                g.DrawString(title, titleFont, ink, 16, 12);
                g.DrawString(unit, smallFont, muted, 18, 39);
                var latest = Live && Data != null && Data.Count > 0 ? Values(Data[Data.Count-1]) : null;
                for (int axis = 0; axis < 3; ++axis) {
                    using (var brush = new SolidBrush(axes[axis])) {
                        string value = latest == null ? "—" : latest[axis].ToString(gyro ? "+0.00;-0.00;0.00" : "+0.000;-0.000;0.000");
                        g.DrawString("XYZ"[axis] + "  " + value, valueFont, brush, r.Width - 340 + axis * 108, 17);
                    }
                }
                var plot = new Rectangle(68, 61, r.Width - 87, r.Height - 89);
                double limit = gyro ? 5 : 1;
                if (Data != null) foreach (var sample in Data) foreach (double value in Values(sample)) limit = Math.Max(limit, Math.Abs(value) * 1.06);
                double scale = Math.Pow(10, Math.Floor(Math.Log10(limit)));
                limit = Math.Ceiling(limit / scale) * scale;
                for (int i = 0; i <= 4; ++i) {
                    float y = plot.Top + i * plot.Height / 4f;
                    double label = limit * (1 - i / 2.0);
                    g.DrawLine(i == 2 ? zero : grid, plot.Left, y, plot.Right, y);
                    g.DrawString(label.ToString("0.##"), smallFont, muted, 16, y - 7);
                }
                for (int i = 0; i <= 5; ++i) {
                    float x = plot.Left + i * plot.Width / 5f;
                    g.DrawLine(grid, x, plot.Top, x, plot.Bottom);
                    g.DrawString((i * 2 - 10).ToString() + " с", smallFont, muted, x - 11, plot.Bottom + 5);
                }
                if (Data == null || Data.Count == 0) {
                    string hint = "Здесь появятся показания датчика";
                    g.DrawString(hint, smallFont, muted, plot.Left + (plot.Width - g.MeasureString(hint, smallFont).Width) / 2, plot.Top + plot.Height / 2 - 15);
                    return;
                }
                var clip = g.Save();
                g.SetClip(plot);
                for (int axis = 0; axis < 3; ++axis) using (var pen = new Pen(axes[axis], 1.8f)) {
                    Sample previous = null;
                    PointF prevPoint = new PointF();
                    foreach (var sample in Data) {
                        var point = new PointF(plot.Right - (float)((Now - sample.Time) * plot.Width / 10),
                            plot.Top + (float)((1 - Values(sample)[axis] / limit) * plot.Height / 2));
                        if (previous != null && sample.Time - previous.Time <= .38) g.DrawLine(pen, prevPoint, point);
                        previous = sample; prevPoint = point;
                    }
                }
                g.Restore(clip);
            }
        }

        protected override void Dispose(bool disposing) {
            if (disposing) { titleFont.Dispose(); valueFont.Dispose(); smallFont.Dispose(); }
            base.Dispose(disposing);
        }
    }

    sealed class MonitorWindow : Form {
        readonly Color muted = Color.FromArgb(83, 103, 124);
        readonly Color dark = Color.FromArgb(22, 38, 59);
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly List<Sample> history = new List<Sample>();
        readonly ComboBox ports = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 94 };
        readonly Button connect = new Button { Text = "Подключить", Width = 128, Height = 32 };
        readonly Label status = new Label { AutoSize = true, Text = "Отключено" };
        readonly Label metrics = new Label { AutoSize = true, Anchor = AnchorStyles.Right };
        readonly SensorChart accel = new SensorChart("Акселерометр", "Ускорение, g", false);
        readonly SensorChart gyro = new SensorChart("Гироскоп", "Угловая скорость, °/с", true);
        readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer { Interval = 80 };
        UsbReader reader;
        bool stopping;

        public MonitorWindow(string requestedPort) {
            Text = "Spine Smart · USB-монитор";
            Font = new Font("Segoe UI", 10);
            ForeColor = dark;
            BackColor = Color.FromArgb(241, 245, 250);
            ClientSize = new Size(980, 670);
            MinimumSize = new Size(740, 560);
            StartPosition = FormStartPosition.CenterScreen;
            AutoScaleMode = AutoScaleMode.Font;

            var root = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 6, Padding = new Padding(18, 12, 18, 12) };
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 50));
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 43));
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 32));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 50));
            root.RowStyles.Add(new RowStyle(SizeType.Percent, 50));
            root.RowStyles.Add(new RowStyle(SizeType.Absolute, 24));
            var title = new Label { Text = "Spine Smart", Font = new Font("Segoe UI", 22, FontStyle.Bold), Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft };
            root.Controls.Add(title, 0, 0);
            var controls = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false, Margin = Padding.Empty };
            controls.Controls.Add(new Label { Text = "USB-порт", AutoSize = true, Margin = new Padding(0, 9, 8, 0) });
            ports.Margin = new Padding(0, 6, 9, 0);
            controls.Controls.Add(ports);
            connect.FlatStyle = FlatStyle.Flat;
            connect.FlatAppearance.BorderSize = 0;
            connect.BackColor = Color.FromArgb(29, 85, 169);
            connect.ForeColor = Color.White;
            controls.Controls.Add(connect);
            root.Controls.Add(controls, 0, 1);
            var line = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, Margin = new Padding(2, 0, 4, 0) };
            line.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 70));
            line.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 30));
            status.Anchor = AnchorStyles.Left;
            status.ForeColor = muted;
            line.Controls.Add(status, 0, 0); metrics.ForeColor = muted; line.Controls.Add(metrics, 1, 0);
            root.Controls.Add(line, 0, 2);
            accel.Margin = new Padding(0, 2, 0, 8);
            gyro.Margin = new Padding(0, 2, 0, 4);
            accel.Data = gyro.Data = history;
            root.Controls.Add(accel, 0, 3); root.Controls.Add(gyro, 0, 4);
            root.Controls.Add(new Label { Text = "Последние 10 секунд  ·  Оси X, Y, Z относятся к датчику", Dock = DockStyle.Fill, ForeColor = muted, TextAlign = ContentAlignment.BottomLeft }, 0, 5);
            Controls.Add(root);

            RefreshPorts(requestedPort);
            ports.DropDown += (sender, args) => RefreshPorts(null);
            connect.Click += (sender, args) => {
                if (reader == null) Connect();
                else if (!stopping) { stopping = true; connect.Enabled = false; reader.Stop(); }
            };
            timer.Tick += (sender, args) => UpdateReadings();
            FormClosed += (sender, args) => { timer.Stop(); timer.Dispose(); if (reader != null) reader.Dispose(); };
            timer.Start();
            if (requestedPort != null) Shown += (sender, args) => { if (requestedPort.Equals(ports.Text, StringComparison.OrdinalIgnoreCase)) Connect(); };
        }

        void RefreshPorts(string hint) {
            string previous = hint ?? ports.Text;
            var available = SerialPort.GetPortNames().OrderBy(p => p.Length).ThenBy(p => p).ToArray();
            ports.Items.Clear(); ports.Items.AddRange(available);
            if (available.Contains(previous)) ports.SelectedItem = previous;
            else if (available.Contains("COM9")) ports.SelectedItem = "COM9";
            else if (available.Contains("COM5")) ports.SelectedItem = "COM5";
            else if (available.Length == 1) ports.SelectedIndex = 0;
        }

        void Connect() {
            if (ports.SelectedItem == null) { status.Text = "Выбери COM-порт ESP"; return; }
            history.Clear(); stopping = false;
            reader = new UsbReader(ports.Text, clock);
            ports.Enabled = false;
            connect.Text = "Отключить";
        }

        void UpdateReadings() {
            var now = clock.Elapsed.TotalSeconds;
            if (reader != null) {
                Sample sample;
                while (reader.Samples.TryDequeue(out sample)) history.Add(sample);
                status.Text = stopping ? "Отключаюсь…" : reader.Notice;
                if (reader.Completion.IsCompleted) {
                    status.Text = reader.Notice; reader.Dispose(); reader = null;
                    ports.Enabled = connect.Enabled = true; connect.Text = "Подключить";
                }
            }
            history.RemoveAll(s => now - s.Time > 10);
            bool live = reader != null && reader.HasData && history.Count > 0 && now - history[history.Count-1].Time < .6;
            status.ForeColor = live ? Color.FromArgb(0, 112, 84) : muted;
            if (live) {
                var latest = history[history.Count-1];
                int count = history.Count(s => now - s.Time < 2);
                string rate = latest.Time - history[0].Time >= 2 ? (count / 2.0).ToString("0.#") + " Гц  ·  " : "";
                metrics.Text = rate + (latest.Still ? "Покой" : "Движение");
            } else metrics.Text = "";
            accel.Live = gyro.Live = live;
            accel.Now = gyro.Now = now;
            accel.Invalidate(); gyro.Invalidate();
        }
    }

    static class Program {
        [STAThread]
        static int Main(string[] args) {
            if (args.Length == 2 && args[0] == "--probe") return Probe(args[1]);
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MonitorWindow(args.Length == 1 ? args[0] : null));
            return 0;
        }

        static int Probe(string port) {
            var clock = Stopwatch.StartNew();
            using (var reader = new UsbReader(port, clock)) {
                var list = new List<Sample>();
                while (clock.Elapsed.TotalSeconds < 4.5 && !reader.Completion.IsCompleted) {
                    Sample value;
                    while (reader.Samples.TryDequeue(out value)) list.Add(value);
                    Thread.Sleep(25);
                }
                reader.Stop(); reader.Completion.Wait(1500);
                if (list.Count < 2) { Console.WriteLine("No live samples: " + reader.Notice); return 1; }
                var last = list[list.Count - 1];
                double hz = (list.Count - 1) / (last.Time - list[0].Time);
                Console.WriteLine("Samples={0}; approx={1:F1} Hz; accel_g=[{2}]; gyro_dps=[{3}]", list.Count, hz,
                    string.Join(", ", last.Accel.Select(n => n.ToString("F4", CultureInfo.InvariantCulture))),
                    string.Join(", ", last.Gyro.Select(n => n.ToString("F3", CultureInfo.InvariantCulture))));
                return 0;
            }
        }
    }
}
